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
    untokened: Vec<u32>,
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
        }) || self.untokened.iter().any(|&i| self.rules[i as usize].matches(arena, req))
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
            None => idx.untokened.push(i),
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
        let req = Req { url: &url, page, third };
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
