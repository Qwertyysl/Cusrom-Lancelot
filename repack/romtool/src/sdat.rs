//! Tukar antara format block-OTA (`*.new.dat` + `*.transfer.list` v4) dan imej raw.
use crate::Res;
use std::fs::File;
use std::io::{copy, BufReader, BufWriter, Read, Seek, SeekFrom, Write};

const BS: u64 = 4096;

/// Julat blok [a, b).
type Range = (u64, u64);

fn parse(s: &str) -> Res<Vec<Range>> {
    let v = s.trim().split(',').map(str::parse).collect::<Result<Vec<u64>, _>>()?;
    if v[0] as usize != v.len() - 1 || v[0] % 2 != 0 || v[1..].chunks(2).any(|r| r[0] > r[1]) {
        return Err(format!("rangeset rosak: {s:.60}").into());
    }
    Ok(v[1..].chunks(2).map(|r| (r[0], r[1])).collect())
}

fn fmt(rs: &[Range]) -> String {
    let mut s = (rs.len() * 2).to_string();
    for (a, b) in rs {
        s += &format!(",{a},{b}");
    }
    s
}

/// Pecah senarai julat kepada kumpulan yang setiap satunya <= `limit` blok.
fn split(ranges: &[Range], limit: u64) -> Vec<Vec<Range>> {
    let (mut out, mut cur, mut n) = (Vec::new(), Vec::new(), 0);
    for &(mut a, b) in ranges {
        while a < b {
            let take = (b - a).min(limit - n);
            cur.push((a, a + take));
            n += take;
            a += take;
            if n == limit {
                out.push(std::mem::take(&mut cur));
                n = 0;
            }
        }
    }
    if !cur.is_empty() {
        out.push(cur);
    }
    out
}

pub fn unpack(tl: &str, dat: &str, out: &str) -> Res {
    let text = std::fs::read_to_string(tl)?;
    let mut lines = text.lines();
    if lines.next().and_then(|v| v.parse::<u32>().ok()).is_none_or(|v| v < 2) {
        return Err("transfer list versi < 2 tidak disokong".into());
    }
    let (mut new, mut max) = (Vec::new(), 0);
    for l in lines.skip(3).filter(|l| !l.trim().is_empty()) {
        let (cmd, ranges) = l.split_once(' ').ok_or("baris transfer list rosak")?;
        if !["new", "zero", "erase"].contains(&cmd) {
            return Err(format!("arahan '{cmd}' tidak disokong (bukan full OTA?)").into());
        }
        let r = parse(ranges)?;
        max = r.iter().map(|r| r.1).chain([max]).max().unwrap_or(0);
        if cmd == "new" {
            new.extend(r);
        }
    }
    let (mut src, mut dst) = (File::open(dat)?, File::create(out)?);
    dst.set_len(max * BS)?;
    for (a, b) in new {
        dst.seek(SeekFrom::Start(a * BS))?;
        let want = (b - a) * BS;
        if copy(&mut (&mut src).take(want), &mut dst)? != want {
            return Err("new.dat terlalu pendek".into());
        }
    }
    println!("[sdat] {out}: {max} blok ({} MiB)", (max * BS) >> 20);
    Ok(())
}

pub fn pack(img: &str, prefix: &str) -> Res {
    let len = std::fs::metadata(img)?.len();
    if len % BS != 0 {
        return Err("saiz imej bukan gandaan 4096".into());
    }
    let nblk = len / BS;
    let mut src = BufReader::with_capacity(1 << 20, File::open(img)?);
    let mut dat = BufWriter::with_capacity(1 << 20, File::create(format!("{prefix}.new.dat"))?);
    let mut data: Vec<Range> = Vec::new();
    let mut blk = [0u8; BS as usize];
    for i in 0..nblk {
        src.read_exact(&mut blk)?;
        if blk == [0; BS as usize] {
            continue;
        }
        dat.write_all(&blk)?;
        match data.last_mut() {
            Some(r) if r.1 == i => r.1 = i + 1,
            _ => data.push((i, i + 1)),
        }
    }
    dat.flush()?;
    let count: u64 = data.iter().map(|r| r.1 - r.0).sum();
    // selang antara data = sifar
    let (mut zero, mut prev) = (Vec::new(), 0);
    for &(a, b) in data.iter().chain([&(nblk, nblk)]) {
        if a > prev {
            zero.push((prev, a));
        }
        prev = b;
    }
    let mut tl = format!("4\n{count}\n0\n0\n");
    // sama seperti AOSP: setiap arahan 'new' maksimum 1024 blok
    for c in split(&data, 1024) {
        tl += &format!("new {}\n", fmt(&c));
    }
    for c in zero.chunks(500) {
        tl += &format!("zero {}\n", fmt(c));
    }
    std::fs::write(format!("{prefix}.transfer.list"), tl)?;
    println!("[sdat] {prefix}: {nblk} blok, {count} berdata");
    Ok(())
}
