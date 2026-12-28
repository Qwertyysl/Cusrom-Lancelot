//! Enjin penapis gaya Adblock Plus (subset): peraturan hos (`||hos^`), corak URL dengan `* ^ | ||`,
//! pilihan `$third-party` / `$domain=`, pengecualian `@@`, sembunyi elemen (`##`) dan fail hosts.
//!
//! Keputusan mesti sama dengan `Filters.java` (sandaran bila pustaka asli gagal dimuat).
//! Susunan memori dipadatkan: hos dan token ialah cincang 64-bit tersusun (carian binari), teks corak
//! dan pemilih berada dalam satu `String` besar, dan peraturan hanya menyimpan julat ke dalamnya.

use std::collections::{HashMap, HashSet};

pub const ALLOW: i32 = 0;
pub const BLOCK: i32 = 1;
pub const EMPTY: i32 = 2;

#[derive(Clone, Copy, PartialEq)]
enum Party {
    Any,
    Third,
    First,
}

/// Julat bait dalam arena teks.
#[derive(Clone, Copy)]
struct Span(u32, u32);

impl Span {
    fn of(self, arena: &str) -> &str {
        &arena[self.0 as usize..self.1 as usize]
    }
}

struct Domains {
    inc: Vec<Box<str>>,
    exc: Vec<Box<str>>,
}

struct Rule {
    pat: Span,
    host_anchor: bool,
    start_anchor: bool,
    end_anchor: bool,
    party: Party,
    domains: Option<Box<Domains>>,
}

/// Peraturan diindeks mengikut token; yang tiada token selamat sentiasa disemak.
#[derive(Default)]
struct Index {
    rules: Vec<Rule>,
    /// (cincang token, indeks peraturan), tersusun.
    toks: Vec<(u64, u32)>,
    untokened: Vec<Loose>,
}

/// Peraturan tanpa token, dengan dua kepingan 3 bait yang mesti ada dalam URL (0 = tiada syarat).
#[derive(Clone, Copy)]
struct Loose {
    rule: u32,
    need: [u16; 2],
}

/// Set kepingan 3 bait dalam satu URL: menolak hampir semua peraturan tanpa token dengan satu semakan bit.
struct Grams([u64; 128]);

fn gram(b: &[u8]) -> u16 {
    let v = u32::from(b[0]) | u32::from(b[1]) << 8 | u32::from(b[2]) << 16;
    (v.wrapping_mul(0x9E37_79B1) >> 19) as u16
}

impl Grams {
    fn of(u: &[u8]) -> Self {
        let mut g = [0u64; 128];
        for w in u.windows(3) {
            let h = gram(w);
            g[usize::from(h >> 6)] |= 1 << (h & 63);
        }
        g[0] |= 1; // 0 = tiada syarat
        Self(g)
    }

    fn has(&self, h: u16) -> bool {
        self.0[usize::from(h >> 6)] >> (h & 63) & 1 == 1
    }
}

impl Loose {
    fn new(rule: u32, pat: &str) -> Self {
        // jujukan terpanjang tanpa `*` dan `^` mesti muncul seadanya dalam URL
        let lit = pat.as_bytes().split(|c| matches!(c, b'*' | b'^')).max_by_key(|s| s.len()).unwrap_or(&[]);
        let need = if lit.len() < 3 { [0; 2] } else { [gram(&lit[lit.len() / 2 - 1..]), gram(&lit[lit.len() - 3..])] };
        Self { rule, need }
    }
}

impl Index {
    fn is_empty(&self) -> bool {
        self.rules.is_empty()
    }

    fn any(&self, arena: &str, toks: &[u64], req: &Req) -> bool {
        toks.iter().any(|&t| {
            let from = self.toks.partition_point(|e| e.0 < t);
            self.toks[from..]
                .iter()
                .take_while(|e| e.0 == t)
                .any(|e| self.rules[e.1 as usize].matches(arena, req))
        }) || self.untokened.iter().any(|l| {
            l.need.iter().all(|&g| req.grams.has(g)) && self.rules[l.rule as usize].matches(arena, req)
        })
    }

    fn finish(&mut self) {
        self.toks.sort_unstable();
        self.toks.shrink_to_fit();
        self.rules.shrink_to_fit();
    }
}

struct Req<'a> {
    url: &'a str,
    page: Option<&'a str>,
    third: bool,
    grams: Grams,
}

#[derive(Default)]
pub struct Filters {
    hosts: Vec<u64>,
    hosts3p: Vec<u64>,
    allow_hosts: Vec<u64>,
    block: Index,
    except: Index,
    redirect: Index,
    /// Teks corak dan pemilih.
    arena: String,
    generic_css: String,
    /// (cincang domain, pemilih): susunan asal dikekalkan dalam setiap domain.
    specific: Vec<(u64, Span)>,
    no_generic: HashSet<Box<str>>,
    no_cosmetic: HashSet<Box<str>>,
    pub rule_count: usize,
    pub generic_count: usize,
    pub dropped_generic: usize,
}

const NOOP: &[&str] = &[
    "noopjs", "noop.js", "nooptext", "noop.txt", "noop.html", "noopframe", "noop.css", "empty",
    "1x1.gif", "1x1-transparent.gif", "2x2.png", "2x2-transparent.png", "3x2.png",
    "3x2-transparent.png", "32x32.png", "32x32-transparent.png", "noopmp3-0.1s", "noop-0.1s.mp3",
    "noopmp4-1s", "noop-1s.mp4", "noopvast-2.0", "noop-vast2.xml", "noopvast-3.0", "noop-vast3.xml",
    "noopvast-4.0", "noop-vast4.xml", "noopvmap-1.0", "noop-vmap1.0.xml", "click2load.html",
];

/// Jenis sumber: diterima tetapi tidak dibezakan.
const TYPES: &[&str] = &[
    "script", "image", "stylesheet", "xmlhttprequest", "subdocument", "media", "font", "object",
    "other", "ping", "websocket", "match-case", "important", "all", "xhr", "frame", "css", "subdoc",
    "beacon",
];

/// `String.trim()` Java: buang semua aksara <= U+0020 di kedua-dua hujung.
fn jtrim(s: &str) -> &str {
    s.trim_matches(|c: char| c <= ' ')
}

// ---------------------------------------------------------------------- bina

#[derive(Default)]
pub struct Builder {
    f: Filters,
    generic: Vec<Box<str>>,
    generic_seen: HashSet<Box<str>>,
    generic_ex: HashSet<Box<str>>,
    /// Selektor yang sama untuk banyak laman disimpan sekali sahaja.
    pool: HashMap<Box<str>, Span>,
}

#[derive(Default)]
struct Opts {
    party: Option<Party>,
    redirect: bool,
    inc: Vec<Box<str>>,
    exc: Vec<Box<str>>,
}

impl Builder {
    /// Satu fail senarai (UTF-8; bait rosak diganti U+FFFD). Baris tamat dengan \n, \r atau \r\n.
    pub fn add_bytes(&mut self, data: &[u8]) {
        for line in String::from_utf8_lossy(data).split(['\n', '\r']) {
            self.add(line);
        }
    }

    pub fn add(&mut self, raw: &str) {
        let line = jtrim(raw);
        if line.is_empty()
            || line.starts_with(['!', '['])
            || (line.starts_with('#') && !line.starts_with("##") && !line.starts_with("#@#"))
        {
            return;
        }
        if line.starts_with("0.0.0.0 ") || line.starts_with("127.0.0.1 ") {
            self.hosts_line(line);
            return;
        }
        let ci = line.find("##");
        if let Some(ex) = line.find("#@#") {
            if ci.is_none_or(|c| ex < c) {
                if ex == 0 {
                    self.generic_ex.insert(line[3..].into());
                }
                return;
            }
        }
        if let Some(c) = ci {
            self.cosmetic(&line[..c], &line[c + 2..]);
            return;
        }
        if ["#?#", "#$#", "#%#", "$$"].iter().any(|x| line.contains(x)) {
            return;
        }
        self.network(line);
    }

    fn hosts_line(&mut self, line: &str) {
        let mut h = jtrim(&line[line.find(' ').unwrap_or(0) + 1..]);
        if let Some(sp) = h.find(' ').filter(|&i| i > 0) {
            h = &h[..sp];
        }
        if let Some(hc) = h.find('#') {
            h = jtrim(&h[..hc]);
        }
        if h.find('.').is_some_and(|i| i > 0) && h != "0.0.0.0" {
            self.f.hosts.push(hash(&h.to_lowercase()));
            self.f.rule_count += 1;
        }
    }

    fn cosmetic(&mut self, doms: &str, sel: &str) {
        const UNSUPPORTED: &[&str] = &[
            ":-abp-", ":has-text", ":upward", ":xpath", ":matches-", ":remove", ":style(", "{",
        ];
        if sel.is_empty()
            || sel.starts_with("+js")
            || sel.starts_with('^')
            || UNSUPPORTED.iter().any(|x| sel.contains(x))
        {
            return;
        }
        if doms.is_empty() {
            if self.generic_seen.insert(sel.into()) {
                self.generic.push(sel.into());
            }
            return;
        }
        let mut span = None;
        for d in doms.split(',') {
            let d = jtrim(d).to_lowercase();
            if d.is_empty() || d.starts_with('~') {
                continue;
            }
            let s = match span {
                Some(s) => s,
                None => *span.insert(self.intern(sel)),
            };
            self.f.specific.push((hash(&d), s));
        }
    }

    fn intern(&mut self, sel: &str) -> Span {
        if let Some(&s) = self.pool.get(sel) {
            return s;
        }
        let s = self.store(sel);
        self.pool.insert(sel.into(), s);
        s
    }

    fn store(&mut self, s: &str) -> Span {
        let from = self.f.arena.len();
        self.f.arena.push_str(s);
        Span(from as u32, self.f.arena.len() as u32)
    }

    fn network(&mut self, full: &str) {
        let mut line = full;
        let exception = line.starts_with("@@");
        if exception {
            line = &line[2..];
            if self.cosmetic_exception(line) {
                return;
            }
        }
        if line.len() > 2 && line.starts_with('/') && line.ends_with('/') {
            return; // regex
        }
        let mut o = Opts::default();
        if let Some(d) = line.rfind('$').filter(|&d| d > 0 && !line[d..].contains('/')) {
            match options(&line[d + 1..], exception) {
                Some(x) => o = x,
                None => return,
            }
            line = &line[..d];
        }
        let (mut host_anchor, mut start_anchor, mut end_anchor) = (false, false, false);
        if let Some(r) = line.strip_prefix("||") {
            host_anchor = true;
            line = r;
        } else if let Some(r) = line.strip_prefix('|') {
            start_anchor = true;
            line = r;
        }
        if let Some(r) = line.strip_suffix('|') {
            end_anchor = true;
            line = r;
        }
        let lower = line.to_lowercase();
        let pat = if host_anchor { &lower[..] } else { lower.trim_start_matches('*') };
        if pat.is_empty() || pat == "*" {
            return;
        }
        let party = o.party.unwrap_or(Party::Any);
        self.f.rule_count += 1;
        // ||hos^ tulen -> set hos (paling laju)
        if host_anchor && o.inc.is_empty() && o.exc.is_empty() && !end_anchor && !o.redirect {
            let h = pat.strip_suffix('^').unwrap_or(pat);
            if is_host(h) {
                let set = match (exception, party) {
                    (true, _) => Some(&mut self.f.allow_hosts),
                    (_, Party::Third) => Some(&mut self.f.hosts3p),
                    (_, Party::Any) => Some(&mut self.f.hosts),
                    _ => None,
                };
                if let Some(set) = set {
                    set.push(hash(h));
                    return;
                }
                // $first-party: Java mengira peraturan ini dua kali (addPattern + ruleCount)
                self.f.rule_count += 1;
            }
        }
        let tok = token(host_anchor || start_anchor, end_anchor, pat).map(hash);
        let rule = Rule {
            pat: self.store(pat),
            host_anchor,
            start_anchor,
            end_anchor,
            party,
            domains: (!o.inc.is_empty() || !o.exc.is_empty())
                .then(|| Box::new(Domains { inc: o.inc, exc: o.exc })),
        };
        let idx = if exception {
            &mut self.f.except
        } else if o.redirect {
            &mut self.f.redirect
        } else {
            &mut self.f.block
        };
        let i = idx.rules.len() as u32;
        idx.rules.push(rule);
        match tok {
            Some(t) => idx.toks.push((t, i)),
            None => idx.untokened.push(Loose::new(i, pat)),
        }
    }

    /// `@@||hos^$generichide|ghide|elemhide|ehide`: matikan CSS sembunyi untuk hos itu.
    fn cosmetic_exception(&mut self, line: &str) -> bool {
        let (Some(d), Some(rest)) = (line.rfind('$'), line.strip_prefix("||")) else { return false };
        let opts = line[d + 1..].to_lowercase();
        let has = |names: &[&str]| opts.split(',').any(|o| names.contains(&o));
        let all = has(&["elemhide", "ehide", "document", "doc"]);
        if !all && !has(&["generichide", "ghide"]) {
            return false;
        }
        let h = rest.get(..d.saturating_sub(2)).unwrap_or("");
        let h = h.strip_suffix('^').unwrap_or(h);
        if is_host(h) {
            let set = if all { &mut self.f.no_cosmetic } else { &mut self.f.no_generic };
            set.insert(h.into());
        }
        true
    }

    pub fn build(self) -> Filters {
        let Builder { mut f, generic, generic_ex, .. } = self;
        for set in [&mut f.hosts, &mut f.hosts3p, &mut f.allow_hosts] {
            set.sort_unstable();
            set.dedup();
            set.shrink_to_fit();
        }
        for i in [&mut f.block, &mut f.except, &mut f.redirect] {
            i.finish();
        }
        f.specific.sort_by_key(|e| e.0); // stabil: susunan asal kekal
        f.specific.shrink_to_fit();
        f.arena.shrink_to_fit();
        // Pemilih umum tanpa id/kelas/tag di bahagian paling kanan disemak Chromium pada SETIAP elemen:
        // diberi tag jika boleh, jika tidak dibuang (lihat Filters.java).
        let (mut out, mut seen) = (Vec::<String>::new(), HashSet::<String>::new());
        for sel in generic.iter().filter(|s| !generic_ex.contains(*s)) {
            let s = if cheap(sel) { Some(sel.to_string()) } else { tagged(sel) };
            match s {
                None => f.dropped_generic += 1,
                Some(s) => {
                    if seen.insert(s.clone()) {
                        out.push(s);
                    }
                }
            }
        }
        f.generic_count = out.len();
        css(&mut f.generic_css, out.iter().map(|s| s.as_str()));
        f.generic_css.shrink_to_fit();
        f
    }
}

// ---------------------------------------------------------------------- simpan

/// Naikkan setiap kali peraturan huraian atau susunan fail berubah.
const MAGIC: u64 = 0x4355_5346_494c_0001;

/// Semakan kandungan, 8 bait sekali.
fn sum(b: &[u8]) -> u64 {
    let c = b.chunks_exact(8);
    let tail = c.remainder().iter().fold(b.len() as u64, |h, &x| h << 8 ^ u64::from(x));
    c.fold(tail, |h, x| {
        (h ^ u64::from_le_bytes(x.try_into().unwrap_or_default())).wrapping_mul(0x9E37_79B9_7F4A_7C15).rotate_left(29)
    })
}

struct Out(Vec<u8>);

impl Out {
    fn n(&mut self, v: usize) {
        self.0.extend((v as u32).to_le_bytes());
    }
    fn str(&mut self, s: &str) {
        self.n(s.len());
        self.0.extend(s.as_bytes());
    }
    fn longs(&mut self, v: &[u64]) {
        self.n(v.len());
        v.iter().for_each(|x| self.0.extend(x.to_le_bytes()));
    }
    fn strs<'a>(&mut self, n: usize, v: impl Iterator<Item = &'a Box<str>>) {
        self.n(n);
        v.for_each(|s| self.str(s));
    }
}

/// Pembaca yang tidak pernah panik: fail rosak menjadi None dan senarai dihurai semula.
struct In<'a>(&'a [u8]);

impl<'a> In<'a> {
    fn take(&mut self, n: usize) -> Option<&'a [u8]> {
        let (a, b) = self.0.split_at_checked(n)?;
        self.0 = b;
        Some(a)
    }
    fn n(&mut self) -> Option<usize> {
        Some(u32::from_le_bytes(self.take(4)?.try_into().ok()?) as usize)
    }
    fn u32(&mut self) -> Option<u32> {
        Some(self.n()? as u32)
    }
    fn long(&mut self) -> Option<u64> {
        Some(u64::from_le_bytes(self.take(8)?.try_into().ok()?))
    }
    fn str(&mut self) -> Option<&'a str> {
        let n = self.n()?;
        std::str::from_utf8(self.take(n)?).ok()
    }
    fn longs(&mut self) -> Option<Vec<u64>> {
        let n = self.n()?;
        let b = self.take(n.checked_mul(8)?)?;
        Some(b.chunks_exact(8).map(|x| u64::from_le_bytes(x.try_into().unwrap_or_default())).collect())
    }
    fn strs<C: FromIterator<Box<str>>>(&mut self) -> Option<C> {
        (0..self.n()?).map(|_| self.str().map(Into::into)).collect()
    }
    fn span(&mut self, arena: &str) -> Option<Span> {
        let s = Span(self.u32()?, self.u32()?);
        arena.get(s.0 as usize..s.1 as usize).map(|_| s)
    }
}

impl Index {
    fn write(&self, o: &mut Out) {
        o.n(self.rules.len());
        for r in &self.rules {
            o.n(r.pat.0 as usize);
            o.n(r.pat.1 as usize);
            let party = match r.party {
                Party::Any => 0,
                Party::Third => 1,
                Party::First => 2,
            };
            o.0.push(
                party | u8::from(r.host_anchor) << 2 | u8::from(r.start_anchor) << 3 | u8::from(r.end_anchor) << 4
                    | u8::from(r.domains.is_some()) << 5,
            );
            if let Some(d) = &r.domains {
                o.strs(d.inc.len(), d.inc.iter());
                o.strs(d.exc.len(), d.exc.iter());
            }
        }
        o.n(self.toks.len());
        for t in &self.toks {
            o.0.extend(t.0.to_le_bytes());
            o.n(t.1 as usize);
        }
        o.n(self.untokened.len());
        self.untokened.iter().for_each(|l| o.n(l.rule as usize));
    }

    fn read(i: &mut In, arena: &str) -> Option<Self> {
        let mut x = Self::default();
        for _ in 0..i.n()? {
            let pat = i.span(arena)?;
            let f = i.take(1)?[0];
            x.rules.push(Rule {
                pat,
                host_anchor: f & 4 != 0,
                start_anchor: f & 8 != 0,
                end_anchor: f & 16 != 0,
                party: [Party::Any, Party::Third, Party::First][usize::from(f & 3).min(2)],
                domains: if f & 32 != 0 { Some(Box::new(Domains { inc: i.strs()?, exc: i.strs()? })) } else { None },
            });
        }
        let n = x.rules.len() as u32;
        for _ in 0..i.n()? {
            x.toks.push((i.long()?, i.u32().filter(|&r| r < n)?));
        }
        for _ in 0..i.n()? {
            let r = i.u32().filter(|&r| r < n)?;
            x.untokened.push(Loose::new(r, x.rules[r as usize].pat.of(arena)));
        }
        Some(x)
    }
}

impl Filters {
    /// Enjin siap guna untuk dibaca semula oleh `restore`; `key` mengenal pasti senarai asalnya.
    pub fn save(&self, key: u64) -> Vec<u8> {
        let mut o = Out(Vec::with_capacity(self.arena.len() + self.hosts.len() * 8 + (1 << 20)));
        o.str(&self.arena);
        o.str(&self.generic_css);
        for v in [&self.hosts, &self.hosts3p, &self.allow_hosts] {
            o.longs(v);
        }
        for x in [&self.block, &self.except, &self.redirect] {
            x.write(&mut o);
        }
        o.n(self.specific.len());
        for (h, s) in &self.specific {
            o.0.extend(h.to_le_bytes());
            o.n(s.0 as usize);
            o.n(s.1 as usize);
        }
        for v in [&self.no_generic, &self.no_cosmetic] {
            o.strs(v.len(), v.iter());
        }
        for n in [self.rule_count, self.generic_count, self.dropped_generic] {
            o.n(n);
        }
        let body = sum(&o.0);
        [MAGIC, key, body].iter().flat_map(|v| v.to_le_bytes()).chain(o.0.iter().copied()).collect()
    }

    /// None jika fail rosak, versi lain, atau dibuat daripada senarai lain.
    pub fn restore(data: &[u8], key: u64) -> Option<Self> {
        let mut i = In(data);
        if i.long()? != MAGIC || i.long()? != key || i.long()? != sum(i.0) {
            return None;
        }
        let mut f = Self { arena: i.str()?.into(), generic_css: i.str()?.into(), ..Self::default() };
        for v in [&mut f.hosts, &mut f.hosts3p, &mut f.allow_hosts] {
            *v = i.longs()?;
        }
        for x in [&mut f.block, &mut f.except, &mut f.redirect] {
            *x = Index::read(&mut i, &f.arena)?;
        }
        for _ in 0..i.n()? {
            f.specific.push((i.long()?, i.span(&f.arena)?));
        }
        f.no_generic = i.strs()?;
        f.no_cosmetic = i.strs()?;
        (f.rule_count, f.generic_count, f.dropped_generic) = (i.n()?, i.n()?, i.n()?);
        i.0.is_empty().then_some(f)
    }
}

/// None = peraturan tidak disokong (langkau supaya tidak tersekat berlebihan).
fn options(opts: &str, exception: bool) -> Option<Opts> {
    let mut r = Opts::default();
    for o in opts.split(',') {
        let o = jtrim(o).to_lowercase();
        match &o[..] {
            "" => {}
            "third-party" | "3p" => r.party = Some(Party::Third),
            "~third-party" | "1p" | "first-party" => r.party = Some(Party::First),
            _ => {
                if let Some(l) = o.strip_prefix("domain=").or_else(|| o.strip_prefix("from=")) {
                    let (mut inc, mut exc) = (Vec::new(), Vec::new());
                    for x in l.split('|') {
                        match x.strip_prefix('~') {
                            Some(e) => exc.push(e.into()),
                            None if !x.is_empty() => inc.push(x.into()),
                            None => {}
                        }
                    }
                    if !inc.is_empty() {
                        r.inc = inc;
                    }
                    if !exc.is_empty() {
                        r.exc = exc;
                    }
                } else if TYPES.contains(&&o[..]) {
                    // dianggap mana-mana jenis
                } else {
                    let to = o.strip_prefix("redirect=")?;
                    // hanya pengganti "kosong"; stub berfungsi (gtm, google-ima...) perlu kod sebenar
                    let name = match to.find(':') {
                        Some(c) if c > 0 => &to[..c], // keutamaan "nama:10"
                        _ => to,
                    };
                    if exception || !NOOP.contains(&name) {
                        return None;
                    }
                    r.redirect = true;
                }
            }
        }
    }
    Some(r)
}

fn is_host(h: &str) -> bool {
    h.contains('.')
        && h.bytes().all(|c| matches!(c, b'a'..=b'z' | b'0'..=b'9' | b'.' | b'-' | b'_'))
}

fn alnum(c: u8) -> bool {
    matches!(c, b'a'..=b'z' | b'0'..=b'9' | b'%')
}

/// Jujukan alfanumerik (julat bait) dalam teks.
fn runs(s: &str) -> impl Iterator<Item = (usize, usize)> + '_ {
    let b = s.as_bytes();
    let mut i = 0;
    std::iter::from_fn(move || {
        while i < b.len() && !alnum(b[i]) {
            i += 1;
        }
        let from = i;
        while i < b.len() && alnum(b[i]) {
            i += 1;
        }
        (i > from).then_some((from, i))
    })
}

/// Token selamat: jujukan alfanumerik terpanjang yang dibatasi pemisah dalam corak (bukan `*`).
fn token(left_anchor: bool, right_anchor: bool, pat: &str) -> Option<&str> {
    let b = pat.as_bytes();
    let mut best: Option<&str> = None;
    for (s, e) in runs(pat) {
        let left = if s > 0 { b[s - 1] != b'*' } else { left_anchor };
        let right = if e < b.len() { b[e] != b'*' } else { right_anchor };
        if left && right && e - s >= 2 && best.is_none_or(|t| e - s > t.len()) {
            best = Some(&pat[s..e]);
        }
    }
    best
}

// ---------------------------------------------------------------------- pemilih CSS

/// Pecahkan `s` pada aksara `sep` di luar `[]` dan `()`; memulangkan kedudukan pemisah itu.
fn top_level<'a>(s: &'a str, sep: &'a [char]) -> impl Iterator<Item = usize> + 'a {
    let mut depth = 0i32;
    s.char_indices().filter_map(move |(i, c)| {
        match c {
            '[' | '(' => depth += 1,
            ']' | ')' => depth -= 1,
            c if depth == 0 && sep.contains(&c) => return Some(i),
            _ => {}
        }
        None
    })
}

const COMBINATORS: &[char] = &[' ', '>', '+', '~'];

/// Setiap pemilih dalam senarai berakhir dengan bahagian yang ada `#id`, `.kelas` atau tag.
fn cheap(sel: &str) -> bool {
    let (mut from, mut depth) = (0, 0i32);
    for (i, c) in sel.char_indices() {
        match c {
            '[' | '(' => depth += 1,
            ']' | ')' => depth -= 1,
            ',' if depth == 0 => {
                if !cheap_one(jtrim(&sel[from..i])) {
                    return false;
                }
                from = i + 1;
            }
            _ => {}
        }
    }
    // kurungan tidak seimbang: bahagian akhir tidak disemak (sama seperti versi Java)
    depth != 0 || cheap_one(jtrim(&sel[from..]))
}

fn cheap_one(s: &str) -> bool {
    let cut = top_level(s, COMBINATORS).last().map_or(0, |i| i + 1);
    let last = jtrim(&s[cut..]);
    match last.chars().next() {
        None => false,
        Some(c) if c.is_alphabetic() => true,
        _ => top_level(last, &['#', '.']).next().is_some(),
    }
}

/// `[href^=x]` -> `a[href^=x]` dsb. untuk pemilih atribut tunggal; None jika tidak sesuai.
fn tagged(sel: &str) -> Option<String> {
    if !sel.starts_with('[') || sel.contains(',') || top_level(sel, COMBINATORS).next().is_some() {
        return None;
    }
    let l = sel.to_lowercase();
    if l.starts_with("[href") {
        Some(format!("a{sel}"))
    } else if l.starts_with("[src") {
        Some(format!("img{sel},iframe{sel}"))
    } else if l.starts_with("[title") || l.starts_with("[alt") {
        Some(format!("a{sel},img{sel}"))
    } else {
        None
    }
}

/// Berkumpulan 40 pemilih supaya satu pemilih rosak tidak membatalkan semua.
fn css<'a>(out: &mut String, sels: impl Iterator<Item = &'a str>) {
    let mut n = 0;
    for s in sels {
        if n > 0 {
            out.push_str(if n % 40 == 0 { "{display:none!important}\n" } else { "," });
        }
        out.push_str(s);
        n += 1;
    }
    if n > 0 {
        out.push_str("{display:none!important}\n");
    }
}

// ---------------------------------------------------------------------- padan

impl Filters {
    pub fn host_count(&self) -> usize {
        self.hosts.len()
    }

    /// ALLOW, BLOCK (permintaan digagalkan) atau EMPTY (peraturan `$redirect=noop`).
    pub fn decide(&self, url: &str, host: &str, page: Option<&str>) -> i32 {
        if in_set(&self.allow_hosts, host) {
            return ALLOW;
        }
        let third = page.is_some_and(|p| site(host) != site(p));
        let host_hit = in_set(&self.hosts, host) || (third && in_set(&self.hosts3p, host));
        if host_hit && self.redirect.is_empty() && self.except.is_empty() {
            return BLOCK;
        }
        let url = url.to_lowercase();
        let toks: Vec<u64> =
            runs(&url).filter(|(s, e)| e - s >= 2).map(|(s, e)| hash(&url[s..e])).collect();
        let req = Req { url: &url, page, third, grams: Grams::of(url.as_bytes()) };
        let hit = host_hit || self.block.any(&self.arena, &toks, &req);
        let rd = self.redirect.any(&self.arena, &toks, &req);
        if (!hit && !rd) || self.except.any(&self.arena, &toks, &req) {
            ALLOW
        } else if rd {
            EMPTY
        } else {
            BLOCK
        }
    }

    /// Hos (atau mana-mana domain induknya) ada dalam senarai.
    pub fn host_listed(&self, host: &str) -> bool {
        in_set(&self.hosts, host)
    }

    /// CSS sembunyi elemen untuk hos ini: umum + khusus.
    pub fn hide_css(&self, host: &str, generic: bool) -> String {
        let mut out = String::new();
        if parents(host).any(|h| self.no_cosmetic.contains(h)) {
            return out;
        }
        if generic && !parents(host).any(|h| self.no_generic.contains(h)) {
            out.push_str(&self.generic_css);
        }
        let sels = parents(host).flat_map(|h| {
            let k = hash(h);
            let from = self.specific.partition_point(|e| e.0 < k);
            self.specific[from..].iter().take_while(move |e| e.0 == k)
        });
        css(&mut out, sels.map(|e| e.1.of(&self.arena)));
        out
    }
}

impl Rule {
    fn matches(&self, arena: &str, r: &Req) -> bool {
        match self.party {
            Party::Third if !r.third => return false,
            Party::First if r.third => return false,
            _ => {}
        }
        if let Some(d) = &self.domains {
            let Some(page) = r.page else { return false };
            if domain_in(page, &d.exc) || (!d.inc.is_empty() && !domain_in(page, &d.inc)) {
                return false;
            }
        }
        let u = r.url.as_bytes();
        let mut segs = self.pat.of(arena).split('*');
        let first = segs.next().unwrap_or("").as_bytes();
        let from = |p: usize| seg(u, p, first).is_some_and(|e| self.rest(u, e, segs.clone()));
        if self.host_anchor {
            let Some(hs) = r.url.find("://").map(|i| i + 3) else { return false };
            let he = u[hs..]
                .iter()
                .position(|c| matches!(c, b'/' | b'?' | b':'))
                .map_or(u.len(), |i| hs + i);
            // setiap sempadan label hos
            return (hs..he).any(|p| (p == hs || u[p - 1] == b'.') && from(p));
        }
        if self.start_anchor {
            return from(0);
        }
        if first.is_empty() {
            return from(0);
        }
        let single = segs.clone().next().is_none();
        for p in 0..=u.len() {
            if let Some(e) = seg(u, p, first) {
                if self.rest(u, e, segs.clone()) {
                    return true;
                }
                if !single {
                    return false; // padanan paling awal gagal -> yang lebih lewat juga gagal
                }
            }
        }
        false
    }

    /// Segmen seterusnya selepas `*`: padanan paling awal sentiasa mencukupi (tiada undur semula).
    fn rest<'a>(&self, u: &[u8], mut at: usize, segs: impl Iterator<Item = &'a str>) -> bool {
        let mut segs = segs.map(str::as_bytes).peekable();
        if segs.peek().is_none() {
            return !self.end_anchor || at == u.len();
        }
        while let Some(s) = segs.next() {
            if self.end_anchor && segs.peek().is_none() {
                return (at..=u.len()).any(|p| seg(u, p, s) == Some(u.len()));
            }
            match (at..=u.len()).find_map(|p| seg(u, p, s)) {
                Some(e) => at = e,
                None => return false,
            }
        }
        true
    }
}

/// Padan segmen tepat pada kedudukan p; `^` = pemisah atau hujung. Pulang indeks akhir.
fn seg(u: &[u8], p: usize, s: &[u8]) -> Option<usize> {
    let mut i = p;
    for &c in s {
        if c == b'^' {
            let Some(&x) = u.get(i) else { continue };
            // 0x80..=0xBF: tengah-tengah aksara UTF-8, bukan sempadan
            if matches!(x, b'a'..=b'z' | b'0'..=b'9' | b'_' | b'-' | b'.' | b'%' | 0x80..=0xBF) {
                return None;
            }
            i += 1;
            while u.get(i).is_some_and(|x| matches!(x, 0x80..=0xBF)) {
                i += 1;
            }
        } else {
            if u.get(i) != Some(&c) {
                return None;
            }
            i += 1;
        }
    }
    Some(i)
}

fn domain_in(host: &str, doms: &[Box<str>]) -> bool {
    doms.iter().any(|d| {
        host.strip_suffix(&**d).is_some_and(|pre| pre.is_empty() || pre.ends_with('.'))
    })
}

// ---------------------------------------------------------------------- hos

/// FNV-1a 64-bit atas unit UTF-16 (sama dengan `Filters.hash` Java).
fn hash(s: &str) -> u64 {
    s.encode_utf16()
        .fold(0xcbf29ce484222325, |h, c| (h ^ u64::from(c)).wrapping_mul(0x100000001b3))
}

/// Hos itu sendiri kemudian setiap domain induknya: a.b.c -> b.c -> c.
fn parents(host: &str) -> impl Iterator<Item = &str> {
    std::iter::successors(Some(host), |h| h.split_once('.').map(|x| x.1))
}

fn in_set(set: &[u64], host: &str) -> bool {
    // TLD sahaja tidak disemak (kecuali hos itu sendiri memang satu label)
    !set.is_empty()
        && parents(host)
            .enumerate()
            .take_while(|(i, h)| *i == 0 || h.contains('.'))
            .any(|(_, h)| set.binary_search(&hash(h)).is_ok())
}

/// Anggaran domain berdaftar (eTLD+1) untuk semakan pihak ketiga.
pub fn site(host: &str) -> &str {
    const SLD: &[&str] =
        &["com", "net", "org", "gov", "edu", "co", "ac", "or", "ne", "go", "mil", "nic"];
    let Some(last) = host.rfind('.').filter(|&i| i > 0) else { return host };
    let Some(prev) = host[..last].rfind('.') else { return host };
    if host[last + 1..].encode_utf16().count() == 2 && SLD.contains(&&host[prev + 1..last]) {
        return host[..prev].rfind('.').map_or(host, |p2| &host[p2 + 1..]);
    }
    &host[prev + 1..]
}

#[cfg(test)]
mod tests {
    use super::*;

    const LIST: &str = "||iklan.com^\n||jejak.net^$third-party\n@@||baik.iklan.com/js/\n/*xmtl$domain=a.com|~b.a.com\nbanner*ad.gif|\n\
        ||x.com/a^$redirect=noopjs\n##.ad\na.com,b.my##.iklan\n@@||c.com^$generichide\n0.0.0.0 hos.my\n_x\n";

    fn make() -> Filters {
        let mut b = Builder::default();
        b.add_bytes(LIST.as_bytes());
        b.build()
    }

    #[test]
    fn simpanan_sama_dan_fail_rosak_ditolak() {
        let f = make();
        let d = f.save(9);
        let g = Filters::restore(&d, 9).unwrap();
        for u in ["https://iklan.com/a", "https://q.a.com/z/1xmtl", "https://q.com/banner/1/ad.gif", "https://x.com/a?b", "https://baik.iklan.com/js/x", "https://z.com/a_x"] {
            for p in [None, Some("a.com"), Some("b.a.com")] {
                let h = &u[8..].split('/').next().unwrap();
                assert_eq!(f.decide(u, h, p), g.decide(u, h, p));
            }
        }
        assert_eq!(f.decide("https://q.a.com/z/1xmtl", "q.a.com", Some("a.com")), BLOCK);
        assert_eq!(f.decide("https://z.com/a_x", "z.com", None), BLOCK); // corak 2 aksara tiada kepingan
        for h in ["a.com", "c.com", "z.b.my"] {
            assert_eq!(f.hide_css(h, true), g.hide_css(h, true));
        }
        assert!(Filters::restore(&d, 8).is_none());
        for n in 0..d.len() {
            assert!(Filters::restore(&d[..n], 9).is_none());
            let mut x = d.clone();
            x[n] ^= 0x41;
            assert!(Filters::restore(&x, 9).is_none(), "bait {n}");
            // isi rosak dengan semakan yang betul: ditolak atau dibaca, tidak pernah panik
            if n >= 24 {
                let s = sum(&x[24..]).to_le_bytes();
                x[16..24].copy_from_slice(&s);
                if let Some(f) = Filters::restore(&x, 9) {
                    f.decide("https://iklan.com/a?banner=1", "iklan.com", Some("a.com"));
                    f.hide_css("a.com", true);
                }
            }
        }
    }
}
