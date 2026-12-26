//! romtool: alat repack CusRom dalam Rust. Setiap subarahan menggantikan `repack/<nama>.py` dengan
//! hujah, fail output dan kod keluar yang sama (3 = tampalan tidak selamat, ROM dibina tanpanya).
mod boot;
mod dex;
mod ext4;
mod launcher;
mod ota;
mod pin;
mod sdat;
mod sysui;
mod tuning;
mod zip;

use std::process::ExitCode;

/// Mesej ralat untuk pengguna; kod keluar 1.
type Res<T = ()> = Result<T, Box<dyn std::error::Error>>;

/// Tampalan dibatalkan dengan selamat: tiada fail ditulis, kod keluar 3.
#[derive(Debug)]
struct Unsafe(String);

impl std::fmt::Display for Unsafe {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        write!(f, "BATAL: {}", self.0)
    }
}

impl std::error::Error for Unsafe {}

fn batal<T>(m: impl Into<String>) -> Res<T> {
    Err(Box::new(Unsafe(m.into())))
}

const USAGE: &str = "\
romtool sdat unpack <x.transfer.list> <x.new.dat> <out.img>
romtool sdat pack <in.img> <out_prefix>
romtool bootimg info <boot.img>
romtool bootimg replace-kernel <boot.img> <Image.gz> <out.img>
romtool bootimg vbmeta-flags <vbmeta.img> [<out.img> --disable-verification]
romtool ext4inject <image.img> [--add <dir>] [--remove <laluan>...] [--label <label>]
romtool signzip sign <in.zip> <out.zip> <kunci.pem> <sijil.pem>
romtool signzip verify <zip> <sijil.pem>
romtool dexpatch <services.jar> <out.jar>
romtool dexpatch settings <Settings.apk> <out.apk>
romtool launcherpatch <Launcher3QuickStep.apk> <out.apk>
romtool sysuipatch <SystemUI.apk> <out.apk>
romtool tuning <powerhint.json> <out.json> <asal|seimbang|laju>";

fn run(args: &[&str]) -> Res {
    match args {
        ["sdat", "unpack", tl, dat, out] => sdat::unpack(tl, dat, out),
        ["sdat", "pack", img, prefix] => sdat::pack(img, prefix),
        ["bootimg", "info", img] => boot::info(img),
        ["bootimg", "replace-kernel", img, kernel, out] => boot::replace_kernel(img, kernel, out),
        ["bootimg", "vbmeta-flags", img] => boot::vbmeta_flags(img, None, false),
        ["bootimg", "vbmeta-flags", img, out] => boot::vbmeta_flags(img, Some(out), false),
        ["bootimg", "vbmeta-flags", img, out, "--disable-verification"] => {
            boot::vbmeta_flags(img, Some(out), true)
        }
        ["ext4inject", img, rest @ ..] => ext4::main(img, rest),
        ["signzip", "sign", src, dst, key, cert] => ota::sign(src, dst, key, cert),
        ["signzip", "verify", zip, cert] => ota::verify(zip, cert),
        ["dexpatch", "settings", src, dst] => pin::settings(src, dst),
        ["dexpatch", src, dst] => pin::services(src, dst),
        ["launcherpatch", src, dst] => launcher::patch(src, dst),
        ["sysuipatch", src, dst] => sysui::patch(src, dst),
        ["tuning", src, dst, profile] => tuning::main(src, dst, profile),
        _ => Err(USAGE.into()),
    }
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    match run(&args.iter().map(String::as_str).collect::<Vec<_>>()) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            println!("[{}] {e}", args.first().map_or("romtool", |s| s));
            ExitCode::from(if e.is::<Unsafe>() { 3 } else { 1 })
        }
    }
}
