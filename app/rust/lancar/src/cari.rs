//! Senarai app: susunan nama, carian dan kumpulan.

#[derive(Clone, Debug, Default)]
pub struct App { pub kunci: String, pub nama: String, pub cari: Vec<char>, pub peranan: u8, pub kumpulan: u8, pub guna: f32 }

/// Huruf kecil tanpa tanda aksen, supaya "Cafe" menjumpai "Café".
pub fn ringkas(s: &str) -> Vec<char> {
    s.trim().chars().flat_map(char::to_lowercase).filter(|c| !('\u{300}'..='\u{36f}').contains(c)).map(|c| match c {
        'à'..='å' | 'ā' | 'ă' | 'ą' => 'a', 'ç' | 'ć' | 'č' => 'c', 'è'..='ë' | 'ē' | 'ę' | 'ě' => 'e', 'ì'..='ï' | 'ī' | 'ı' => 'i',
        'ñ' | 'ń' | 'ň' => 'n', 'ò'..='ö' | 'ø' | 'ō' | 'ő' => 'o', 'ù'..='ü' | 'ū' | 'ů' | 'ű' => 'u', 'ý' | 'ÿ' => 'y', 'š' | 'ś' | 'ş' => 's',
        'ž' | 'ź' | 'ż' => 'z', 'ğ' => 'g', 'ł' => 'l', _ => c,
    }).collect()
}

impl App {
    /// Rekod daripada Java: kunci \t nama \t peranan \t kumpulan
    pub fn dari(l: &str) -> Option<App> {
        let mut b = l.split('\t');
        let (kunci, nama) = (b.next()?.to_string(), b.next()?.trim().to_string());
        if kunci.is_empty() { return None; }
        let mut n = || b.next().and_then(|v| v.parse().ok()).unwrap_or(0);
        Some(App { cari: ringkas(&nama), peranan: n(), kumpulan: n(), guna: 0.0, nama, kunci })
    }
    pub fn huruf(&self) -> char { match self.cari.first() { Some(c) if c.is_alphabetic() => c.to_uppercase().next().unwrap_or('#'), _ => '#' } }
}

/// Markah padanan; None = tidak sepadan. Awal nama, awal perkataan, huruf pertama setiap perkataan, tengah, kemudian huruf berturutan.
fn markah(a: &App, q: &[char]) -> Option<f32> {
    let n = &a.cari;
    if q.is_empty() { return Some(0.0); }
    let awal = |i: usize| i == 0 || !n[i - 1].is_alphanumeric();
    let m = if n.starts_with(q) { 100.0 }
        else if (0..n.len()).any(|i| awal(i) && n[i..].starts_with(q)) { 80.0 }
        else if q.len() > 1 && { let mula: Vec<char> = (0..n.len()).filter(|&i| awal(i) && n[i].is_alphanumeric()).map(|i| n[i]).collect(); mula.starts_with(q) } { 70.0 }
        else if n.windows(q.len()).any(|w| w == q) { 50.0 }
        else if q.len() > 2 { let mut it = n.iter(); if !q.iter().all(|c| it.any(|x| x == c)) { return None; } 20.0 }
        else { return None };
    Some(m + a.guna.min(20.0) * 0.4 - n.len() as f32 * 0.05)
}

/// Indeks app yang sepadan, terbaik dahulu. Tanpa teks: ikut huruf.
pub fn cari(apps: &[App], q: &str, kumpulan: u8) -> Vec<usize> {
    let q = ringkas(q);
    let mut v: Vec<(f32, usize)> = apps.iter().enumerate().filter(|(_, a)| kumpulan == 0 || a.kumpulan == kumpulan)
        .filter_map(|(i, a)| markah(a, &q).map(|m| (m, i))).collect();
    if q.is_empty() { v.sort_by(|a, b| apps[a.1].cari.cmp(&apps[b.1].cari)); } else { v.sort_by(|a, b| b.0.total_cmp(&a.0).then_with(|| apps[a.1].cari.cmp(&apps[b.1].cari))); }
    v.into_iter().map(|x| x.1).collect()
}

pub fn kerap(apps: &[App], n: usize) -> Vec<usize> {
    let mut v: Vec<usize> = (0..apps.len()).filter(|&i| apps[i].guna > 0.0).collect();
    v.sort_by(|&a, &b| apps[b].guna.total_cmp(&apps[a].guna));
    v.truncate(n);
    v
}
