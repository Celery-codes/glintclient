//! A reader for Minecraft's NBT format, enough to look inside `level.dat`.
//!
//! Files on disk are big-endian and usually gzip-compressed; [`read`] accepts either.

use std::io::Read;

use crate::{Error, Result};

/// Deeper nesting than the game itself accepts is treated as a corrupt file.
const MAX_DEPTH: usize = 512;

#[derive(Debug, Clone, PartialEq)]
pub enum Value {
    Byte(i8),
    Short(i16),
    Int(i32),
    Long(i64),
    Float(f32),
    Double(f64),
    ByteArray(Vec<u8>),
    String(String),
    List(Vec<Value>),
    /// Entries in file order.
    Compound(Vec<(String, Value)>),
    IntArray(Vec<i32>),
    LongArray(Vec<i64>),
}

impl Value {
    /// The entry called `name`, if this is a compound that has one.
    pub fn get(&self, name: &str) -> Option<&Value> {
        match self {
            Value::Compound(entries) => entries.iter().find(|(k, _)| k == name).map(|(_, v)| v),
            _ => None,
        }
    }

    pub fn as_str(&self) -> Option<&str> {
        match self {
            Value::String(s) => Some(s),
            _ => None,
        }
    }

    /// Any of the whole-number types, widened.
    pub fn as_i64(&self) -> Option<i64> {
        match *self {
            Value::Byte(n) => Some(n.into()),
            Value::Short(n) => Some(n.into()),
            Value::Int(n) => Some(n.into()),
            Value::Long(n) => Some(n),
            _ => None,
        }
    }
}

fn corrupt() -> Error {
    Error::Other("the file isn't valid NBT".into())
}

struct Reader<'a> {
    bytes: &'a [u8],
}

impl Reader<'_> {
    fn take(&mut self, n: usize) -> Result<&[u8]> {
        if n > self.bytes.len() {
            return Err(corrupt());
        }
        let (head, rest) = self.bytes.split_at(n);
        self.bytes = rest;
        Ok(head)
    }

    fn array<const N: usize>(&mut self) -> Result<[u8; N]> {
        Ok(self.take(N)?.try_into().expect("take returned N bytes"))
    }

    fn u8(&mut self) -> Result<u8> {
        Ok(self.array::<1>()?[0])
    }

    fn i32(&mut self) -> Result<i32> {
        Ok(i32::from_be_bytes(self.array()?))
    }

    fn i64(&mut self) -> Result<i64> {
        Ok(i64::from_be_bytes(self.array()?))
    }

    /// A length prefix. Negative lengths are corrupt.
    fn len(&mut self) -> Result<usize> {
        usize::try_from(self.i32()?).map_err(|_| corrupt())
    }

    fn string(&mut self) -> Result<String> {
        let len = u16::from_be_bytes(self.array()?) as usize;
        Ok(decode_modified_utf8(self.take(len)?))
    }

    fn value(&mut self, tag: u8, depth: usize) -> Result<Value> {
        if depth > MAX_DEPTH {
            return Err(corrupt());
        }
        Ok(match tag {
            1 => Value::Byte(self.u8()? as i8),
            2 => Value::Short(i16::from_be_bytes(self.array()?)),
            3 => Value::Int(self.i32()?),
            4 => Value::Long(self.i64()?),
            5 => Value::Float(f32::from_be_bytes(self.array()?)),
            6 => Value::Double(f64::from_be_bytes(self.array()?)),
            7 => {
                let len = self.len()?;
                Value::ByteArray(self.take(len)?.to_vec())
            }
            8 => Value::String(self.string()?),
            9 => {
                let element = self.u8()?;
                let len = self.len()?;
                // Every element takes at least a byte, except in a list of "end" tags.
                if element != 0 && len > self.bytes.len() {
                    return Err(corrupt());
                }
                let mut items = Vec::new();
                if element != 0 {
                    for _ in 0..len {
                        items.push(self.value(element, depth + 1)?);
                    }
                }
                Value::List(items)
            }
            10 => {
                let mut entries = Vec::new();
                loop {
                    let tag = self.u8()?;
                    if tag == 0 {
                        break;
                    }
                    let name = self.string()?;
                    entries.push((name, self.value(tag, depth + 1)?));
                }
                Value::Compound(entries)
            }
            11 => {
                let len = self.len()?;
                let bytes = self.take(len.checked_mul(4).ok_or_else(corrupt)?)?;
                Value::IntArray(
                    bytes
                        .as_chunks::<4>()
                        .0
                        .iter()
                        .map(|c| i32::from_be_bytes(*c))
                        .collect(),
                )
            }
            12 => {
                let len = self.len()?;
                let bytes = self.take(len.checked_mul(8).ok_or_else(corrupt)?)?;
                Value::LongArray(
                    bytes
                        .as_chunks::<8>()
                        .0
                        .iter()
                        .map(|c| i64::from_be_bytes(*c))
                        .collect(),
                )
            }
            _ => return Err(corrupt()),
        })
    }
}

/// Java's "modified UTF-8": NUL is two bytes, and characters outside the basic plane
/// are a surrogate pair of three-byte sequences. Bad sequences become U+FFFD.
fn decode_modified_utf8(bytes: &[u8]) -> String {
    let mut units: Vec<u16> = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        let b = bytes[i];
        let continuation = |offset: usize| {
            bytes
                .get(i + offset)
                .filter(|c| *c & 0xC0 == 0x80)
                .map(|c| u16::from(c & 0x3F))
        };
        let (unit, len) = if b < 0x80 {
            (u16::from(b), 1)
        } else if b & 0xE0 == 0xC0 {
            match continuation(1) {
                Some(c1) => ((u16::from(b & 0x1F) << 6) | c1, 2),
                None => (0xFFFD, 1),
            }
        } else if b & 0xF0 == 0xE0 {
            match (continuation(1), continuation(2)) {
                (Some(c1), Some(c2)) => ((u16::from(b & 0x0F) << 12) | (c1 << 6) | c2, 3),
                _ => (0xFFFD, 1),
            }
        } else {
            (0xFFFD, 1)
        };
        units.push(unit);
        i += len;
    }
    String::from_utf16_lossy(&units)
}

/// Parse an NBT file: one named root tag, gzip-compressed or not.
pub fn read(bytes: &[u8]) -> Result<Value> {
    let unpacked;
    let bytes = if bytes.starts_with(&[0x1F, 0x8B]) {
        let mut out = Vec::new();
        flate2::read::GzDecoder::new(bytes)
            .read_to_end(&mut out)
            .map_err(|_| corrupt())?;
        unpacked = out;
        &unpacked[..]
    } else {
        bytes
    };
    let mut reader = Reader { bytes };
    let tag = reader.u8()?;
    reader.string()?;
    reader.value(tag, 0)
}

fn encode_modified_utf8(text: &str) -> Vec<u8> {
    let mut out = Vec::with_capacity(text.len());
    for unit in text.encode_utf16() {
        match unit {
            0x0001..=0x007F => out.push(unit as u8),
            0x0000 | 0x0080..=0x07FF => {
                out.push(0xC0 | (unit >> 6) as u8);
                out.push(0x80 | (unit & 0x3F) as u8);
            }
            _ => {
                out.push(0xE0 | (unit >> 12) as u8);
                out.push(0x80 | ((unit >> 6) & 0x3F) as u8);
                out.push(0x80 | (unit & 0x3F) as u8);
            }
        }
    }
    out
}

fn tag_of(value: &Value) -> u8 {
    match value {
        Value::Byte(_) => 1,
        Value::Short(_) => 2,
        Value::Int(_) => 3,
        Value::Long(_) => 4,
        Value::Float(_) => 5,
        Value::Double(_) => 6,
        Value::ByteArray(_) => 7,
        Value::String(_) => 8,
        Value::List(_) => 9,
        Value::Compound(_) => 10,
        Value::IntArray(_) => 11,
        Value::LongArray(_) => 12,
    }
}

fn too_big() -> Error {
    Error::Other("the data is too large to store as NBT".into())
}

fn write_len(out: &mut Vec<u8>, len: usize) -> Result<()> {
    out.extend(i32::try_from(len).map_err(|_| too_big())?.to_be_bytes());
    Ok(())
}

fn write_string(out: &mut Vec<u8>, text: &str) -> Result<()> {
    let bytes = encode_modified_utf8(text);
    out.extend(
        u16::try_from(bytes.len())
            .map_err(|_| too_big())?
            .to_be_bytes(),
    );
    out.extend(bytes);
    Ok(())
}

fn write_value(out: &mut Vec<u8>, value: &Value) -> Result<()> {
    match value {
        Value::Byte(n) => out.push(*n as u8),
        Value::Short(n) => out.extend(n.to_be_bytes()),
        Value::Int(n) => out.extend(n.to_be_bytes()),
        Value::Long(n) => out.extend(n.to_be_bytes()),
        Value::Float(n) => out.extend(n.to_be_bytes()),
        Value::Double(n) => out.extend(n.to_be_bytes()),
        Value::ByteArray(bytes) => {
            write_len(out, bytes.len())?;
            out.extend(bytes);
        }
        Value::String(text) => write_string(out, text)?,
        Value::List(items) => {
            // A list holds one type, named up front; an empty one is a list of "end".
            let element = items.first().map_or(0, tag_of);
            if items.iter().any(|item| tag_of(item) != element) {
                return Err(Error::Other("an NBT list can't mix types".into()));
            }
            out.push(element);
            write_len(out, items.len())?;
            for item in items {
                write_value(out, item)?;
            }
        }
        Value::Compound(entries) => {
            for (name, entry) in entries {
                out.push(tag_of(entry));
                write_string(out, name)?;
                write_value(out, entry)?;
            }
            out.push(0);
        }
        Value::IntArray(items) => {
            write_len(out, items.len())?;
            for item in items {
                out.extend(item.to_be_bytes());
            }
        }
        Value::LongArray(items) => {
            write_len(out, items.len())?;
            for item in items {
                out.extend(item.to_be_bytes());
            }
        }
    }
    Ok(())
}

/// The bytes of an uncompressed NBT file with `root` as its unnamed root tag, which is
/// how the game writes `servers.dat`.
pub fn write(root: &Value) -> Result<Vec<u8>> {
    let mut out = vec![tag_of(root)];
    write_string(&mut out, "")?;
    write_value(&mut out, root)?;
    Ok(out)
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// Builds NBT bytes for tests: `(tag, name, payload)` entries inside a root compound.
    pub(crate) fn compound(entries: &[(u8, &str, Vec<u8>)]) -> Vec<u8> {
        let mut out = Vec::new();
        for (tag, name, payload) in entries {
            out.push(*tag);
            out.extend((name.len() as u16).to_be_bytes());
            out.extend(name.as_bytes());
            out.extend(payload);
        }
        out.push(0);
        out
    }

    pub(crate) fn string(text: &str) -> Vec<u8> {
        let mut out = (text.len() as u16).to_be_bytes().to_vec();
        out.extend(text.as_bytes());
        out
    }

    /// A root compound with an empty name around `body` (itself from [`compound`]).
    pub(crate) fn root(body: Vec<u8>) -> Vec<u8> {
        let mut out = vec![10, 0, 0];
        out.extend(body);
        out
    }

    #[test]
    fn reads_nested_values() {
        let inner = compound(&[
            (8, "LevelName", string("Hello")),
            (
                4,
                "LastPlayed",
                1_794_270_895_191_i64.to_be_bytes().to_vec(),
            ),
            (3, "GameType", 1_i32.to_be_bytes().to_vec()),
            (1, "hardcore", vec![1]),
            (
                9,
                "list",
                [
                    vec![3],
                    2_i32.to_be_bytes().to_vec(),
                    7_i32.to_be_bytes().to_vec(),
                    9_i32.to_be_bytes().to_vec(),
                ]
                .concat(),
            ),
            (
                11,
                "ints",
                [1_i32.to_be_bytes(), 5_i32.to_be_bytes()].concat(),
            ),
        ]);
        let value = read(&root(compound(&[(10, "Data", inner)]))).unwrap();
        let data = value.get("Data").unwrap();
        assert_eq!(data.get("LevelName").unwrap().as_str(), Some("Hello"));
        assert_eq!(
            data.get("LastPlayed").unwrap().as_i64(),
            Some(1_794_270_895_191)
        );
        assert_eq!(data.get("hardcore").unwrap().as_i64(), Some(1));
        assert_eq!(
            data.get("list"),
            Some(&Value::List(vec![Value::Int(7), Value::Int(9)]))
        );
        assert_eq!(data.get("ints"), Some(&Value::IntArray(vec![5])));
        assert!(data.get("missing").is_none());
    }

    #[test]
    fn reads_gzip_and_rejects_garbage() {
        use std::io::Write;
        let plain = root(compound(&[(8, "a", string("b"))]));
        let mut gz = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::default());
        gz.write_all(&plain).unwrap();
        let value = read(&gz.finish().unwrap()).unwrap();
        assert_eq!(value.get("a").unwrap().as_str(), Some("b"));

        assert!(read(&[]).is_err());
        assert!(read(&plain[..plain.len() - 2]).is_err());
        // A list that claims far more elements than there are bytes.
        let huge = root(compound(&[(
            9,
            "l",
            [vec![3], i32::MAX.to_be_bytes().to_vec()].concat(),
        )]));
        assert!(read(&huge).is_err());
        assert!(read(&[0x1F, 0x8B, 1, 2, 3]).is_err());
    }

    #[test]
    fn writes_what_it_reads() {
        let value = Value::Compound(vec![
            (
                "servers".into(),
                Value::List(vec![Value::Compound(vec![
                    ("name".into(), Value::String("Caf\u{e9} \u{1F600}\0".into())),
                    ("hidden".into(), Value::Byte(1)),
                    ("n".into(), Value::Long(-5)),
                    ("f".into(), Value::Double(1.5)),
                    ("bytes".into(), Value::ByteArray(vec![1, 2, 255])),
                    ("ints".into(), Value::IntArray(vec![-1, 7])),
                    ("longs".into(), Value::LongArray(vec![i64::MIN])),
                    ("empty".into(), Value::List(vec![])),
                ])]),
            ),
            ("short".into(), Value::Short(-2)),
            ("float".into(), Value::Float(0.25)),
        ]);
        let bytes = write(&value).unwrap();
        assert_eq!(&bytes[..3], &[10, 0, 0]);
        assert_eq!(read(&bytes).unwrap(), value);

        let mixed = Value::List(vec![Value::Byte(1), Value::Int(1)]);
        assert!(write(&mixed).is_err());
    }

    #[test]
    fn decodes_javas_utf8() {
        assert_eq!(decode_modified_utf8("Café".as_bytes()), "Café");
        // NUL as C0 80, and U+1F600 as a surrogate pair of three-byte sequences.
        assert_eq!(decode_modified_utf8(&[0x41, 0xC0, 0x80, 0x42]), "A\0B");
        assert_eq!(
            decode_modified_utf8(&[0xED, 0xA0, 0xBD, 0xED, 0xB8, 0x80]),
            "\u{1F600}"
        );
        assert_eq!(
            decode_modified_utf8(&[0x41, 0xFF, 0xE2]),
            "A\u{FFFD}\u{FFFD}"
        );
    }
}
