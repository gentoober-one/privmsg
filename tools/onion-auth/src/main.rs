use std::io::{self, Write};
use x25519_dalek::{PublicKey, StaticSecret};
fn main() -> io::Result<()> {
    let secret = StaticSecret::random();
    let public = PublicKey::from(&secret);
    let mut out = io::stdout().lock();
    out.write_all(secret.as_bytes())?;
    out.write_all(public.as_bytes())?;
    out.flush()
}
