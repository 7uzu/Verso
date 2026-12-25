//! Vorbis comments and pictures, as FLAC and Ogg hold them. Read here rather
//! than by lofty (see `tags`): comments are streamed and only the wanted
//! values are kept.

use std::io::{self, Read, Seek};

use anyhow::{Result, ensure};
use base64::Engine;

use super::check::Codec;
use super::tags::{Fields, READ_BUDGET, picture};
use super::{IMAGE_LIMIT, MAX_TEXT_BYTES, Parsed, read_at, seek_to};

/// The most comments, or FLAC blocks, looked at: room for the chapters some
/// audiobooks keep as two comments each.
const MAX_ITEMS: u32 = 20_000;
/// The largest picture block: the picture and the fields ahead of it.
const MAX_PICTURE: u64 = IMAGE_LIMIT + 4 * 1024;
/// The longest key that is looked for, with its `=`.
const MAX_KEY: usize = "METADATA_BLOCK_PICTURE=".len();

/// The comments and pictures of the FLAC file of `len` bytes whose marker is
/// at `start`, within the first [`READ_BUDGET`] bytes of them.
pub(super) fn flac<R: Read + Seek>(
    reader: &mut R,
    start: u64,
    len: u64,
    fields: &mut Fields,
    out: &mut Parsed,
) -> Result<()> {
    let mut at = start + 4;
    let mut left = READ_BUDGET;
    for _ in 0..MAX_ITEMS {
        if len.saturating_sub(at) < 4 {
            break;
        }
        let mut head = [0; 4];
        read_at(reader, at, &mut head)?;
        let size = u64::from(u32::from_be_bytes([0, head[1], head[2], head[3]]));
        let body = at + 4;
        if size > len - body {
            break;
        }
        let kind = head[0] & 0x7f;
        if kind == 4 || (kind == 6 && size <= MAX_PICTURE) {
            if size > left {
                break;
            }
            left -= size;
        }
        match kind {
            4 => {
                seek_to(reader, body)?;
                comments(&mut reader.by_ref().take(size), fields, out)?;
            }
            6 if size <= MAX_PICTURE => {
                let mut block = vec![0; size as usize];
                read_at(reader, body, &mut block)?;
                picture_block(block, out);
            }
            _ => {}
        }
        if head[0] & 0x80 != 0 {
            break;
        }
        at = body + size;
    }
    Ok(())
}

/// The comments of an Ogg file: its second packet.
pub(super) fn ogg<R: Read + Seek>(reader: &mut R, codec: Codec, fields: &mut Fields, out: &mut Parsed) -> Result<()> {
    let signature: &[u8] = match codec {
        Codec::Vorbis => b"\x03vorbis",
        Codec::Opus => b"OpusTags",
        Codec::Speex => b"",
        Codec::Flac => return Ok(()),
    };
    let mut packet = Packet { reader, next_page: 0, lacing: Vec::new(), segment: 0, at: 0, left: 0, ended: false };
    io::copy(&mut packet, &mut io::sink())?;
    packet.ended = false;
    let mut found = [0; 8];
    let found = &mut found[..signature.len()];
    packet.read_exact(found)?;
    ensure!(found == signature, "no comment packet");
    comments(&mut packet, fields, out)
}

/// One Ogg packet's bytes, joined across its pages, within the first
/// [`READ_BUDGET`] bytes of the file. It reads as ended after the packet;
/// clearing `ended` goes on to the next.
struct Packet<R> {
    reader: R,
    next_page: u64,
    /// The current page's segment sizes, and the next one to take.
    lacing: Vec<u8>,
    segment: usize,
    /// The packet's bytes on this page that are still to be read.
    at: u64,
    left: u64,
    ended: bool,
}

impl<R: Read + Seek> Packet<R> {
    fn next_page(&mut self) -> io::Result<bool> {
        if self.next_page >= READ_BUDGET {
            return Ok(false);
        }
        let mut head = [0; 27];
        seek_to(&mut self.reader, self.next_page)?;
        self.reader.read_exact(&mut head)?;
        if !head.starts_with(b"OggS") {
            return Ok(false);
        }
        self.lacing.resize(usize::from(head[26]), 0);
        self.reader.read_exact(&mut self.lacing)?;
        self.at = self.next_page + 27 + self.lacing.len() as u64;
        self.next_page = self.at + self.lacing.iter().map(|&n| u64::from(n)).sum::<u64>();
        self.segment = 0;
        Ok(true)
    }
}

impl<R: Read + Seek> Read for Packet<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        while self.left == 0 {
            if self.ended || (self.segment == self.lacing.len() && !self.next_page()?) {
                return Ok(0);
            }
            // A segment under 255 bytes ends the packet.
            while let Some(&size) = self.lacing.get(self.segment) {
                self.segment += 1;
                self.left += u64::from(size);
                if size < 255 {
                    self.ended = true;
                    break;
                }
            }
        }
        let len = (buf.len() as u64).min(self.left) as usize;
        seek_to(&mut self.reader, self.at)?;
        let read = self.reader.read(&mut buf[..len])?;
        self.at += read as u64;
        self.left -= read as u64;
        Ok(read)
    }
}

fn le32(data: &mut impl Read) -> io::Result<u32> {
    let mut bytes = [0; 4];
    data.read_exact(&mut bytes)?;
    Ok(u32::from_le_bytes(bytes))
}

/// Reads past the rest of `part`, which must all be there.
fn skip(part: &mut io::Take<impl Read>) -> io::Result<()> {
    io::copy(part, &mut io::sink())?;
    if part.limit() > 0 { Err(io::ErrorKind::UnexpectedEof.into()) } else { Ok(()) }
}

/// A comment header: a vendor, a count, then `KEY=value` entries, each led by
/// its length.
fn comments(data: &mut impl Read, fields: &mut Fields, out: &mut Parsed) -> Result<()> {
    let vendor = le32(data)?;
    skip(&mut data.by_ref().take(vendor.into()))?;
    for _ in 0..le32(data)?.min(MAX_ITEMS) {
        let len = u64::from(le32(data)?);
        comment(&mut data.by_ref().take(len), fields, out)?;
    }
    Ok(())
}

/// One entry, which `entry` holds whole.
fn comment(entry: &mut io::Take<impl Read>, fields: &mut Fields, out: &mut Parsed) -> Result<()> {
    let len = entry.limit();
    let mut head = [0; MAX_KEY];
    let head = &mut head[..len.min(MAX_KEY as u64) as usize];
    entry.read_exact(head)?;
    let Some(equals) = head.iter().position(|&b| b == b'=') else { return Ok(skip(entry)?) };
    let (key, start) = (&head[..equals], &head[equals + 1..]);
    let block = key.eq_ignore_ascii_case(b"METADATA_BLOCK_PICTURE");
    // `COVERART` is the old way: the picture alone.
    let encoded = block || key.eq_ignore_ascii_case(b"COVERART");
    let value_len = len - equals as u64 - 1;
    // In base64.
    let limit = if encoded { MAX_PICTURE.div_ceil(3) * 4 } else { MAX_TEXT_BYTES as u64 };
    if (encoded && value_len > limit) || (!encoded && !Fields::wants(key)) {
        return Ok(skip(entry)?);
    }
    let mut value = Vec::with_capacity(value_len.min(limit) as usize);
    value.extend_from_slice(start);
    entry.by_ref().take(limit - start.len() as u64).read_to_end(&mut value)?;
    skip(entry)?;
    if !encoded {
        match std::str::from_utf8(&value) {
            Ok(text) => fields.add(key, text),
            // The cut fell inside a character.
            Err(e) if e.error_len().is_none() && value_len > limit => {
                fields.add(key, &String::from_utf8_lossy(&value[..e.valid_up_to()]));
            }
            Err(_) => {}
        }
    } else if let Ok(bytes) = base64::engine::general_purpose::STANDARD.decode(&value) {
        drop(value);
        if block {
            picture_block(bytes, out);
        } else {
            picture(out, bytes, false);
        }
    }
    Ok(())
}

/// FLAC's picture block: a type, a MIME type and a description led by their
/// lengths, four numbers, then the picture led by its length.
fn picture_block(mut block: Vec<u8>, out: &mut Parsed) {
    let be = |at: u64| {
        let at = usize::try_from(at).ok()?;
        let bytes = block.get(at..at.checked_add(4)?)?;
        Some(u64::from(u32::from_be_bytes(bytes.try_into().ok()?)))
    };
    let data = || {
        let description = 8 + be(4)?;
        let length = description + 4 + be(description)? + 16;
        let (start, size) = (length + 4, be(length)?);
        (start + size <= block.len() as u64).then_some((be(0)?, start as usize, size as usize))
    };
    let Some((kind, start, size)) = data() else { return };
    block.truncate(start + size);
    block.drain(..start);
    // Type 3 is the front cover.
    picture(out, block, kind == 3);
}
