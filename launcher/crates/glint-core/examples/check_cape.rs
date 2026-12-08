//! Check cape texture files the way the launcher does before an upload:
//! `cargo run -p glint-core --example check_cape -- <file.png>...`
fn main() {
    for path in std::env::args().skip(1) {
        let verdict = std::fs::read(&path)
            .map_err(|e| e.to_string())
            .and_then(|png| glint_core::capes::check_texture(&png).map_err(|e| e.to_string()));
        match verdict {
            Ok(frames) => println!("{path}: ok, {frames} frame(s)"),
            Err(problem) => println!("{path}: {problem}"),
        }
    }
}
