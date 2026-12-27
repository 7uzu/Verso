//! Collect sensitive spans in the original text before emitting replacements.
//! A short secret can occur in a path prefix, a JSON key or even the word
//! "redacted". Replacing it first would hide other matches from later rules.

use serde::de::IgnoredAny;
use std::cmp::Reverse;

#[derive(Default)]
pub struct Redactor {
    needles: Vec<String>,
}

impl Redactor {
    pub fn new(secrets: &[&str], folders: &[&str]) -> Self {
        let mut needles = Vec::new();
        let folders = folders.iter().filter(|s| s.chars().count() >= 4);
        for &needle in secrets.iter().chain(folders).filter(|s| !s.is_empty()) {
            needles.push(needle.to_owned());
            for quoted in [format!("{needle:?}"), serde_json::to_string(needle).unwrap()] {
                needles.push(quoted[1..quoted.len() - 1].to_owned());
            }
        }
        needles.sort_unstable_by(|a, b| b.len().cmp(&a.len()).then(a.cmp(b)));
        needles.dedup();
        Self { needles }
    }

    pub fn redact(&self, text: &str) -> String {
        let mut spans = Vec::new();
        for needle in &self.needles {
            // Advance by one scalar so overlapping matches cannot leak a suffix.
            let mut from = 0;
            while let Some(at) = text[from..].find(needle) {
                let start = from + at;
                from = text.ceil_char_boundary(start + 1);
                spans.push((start, start + needle.len(), "<redacted>"));
            }
        }
        json_values(text, &mut spans);
        let mut offset = 0;
        for raw in text.split_inclusive('\n') {
            let line = raw.trim_end_matches(['\r', '\n']);
            let lower = line.to_ascii_lowercase();
            for header in ["authorization:", "bearer ", "bearer\t", "deepl-auth-key"] {
                for (at, _) in lower.match_indices(header) {
                    let value = line[at + header.len()..].trim_start_matches([' ', '\t', ':', '=']);
                    let start = offset + line.len() - value.len();
                    // A JSON or Debug string may contain a whole header.
                    // Keep its closing quote and the fields after it.
                    let quoted = line[..at].ends_with('"');
                    let value = if quoted { before_quote(value) } else { value };
                    if !value.is_empty() {
                        spans.push((start, start + value.len(), "<redacted>"));
                    }
                    if !quoted {
                        break;
                    }
                }
            }
            paths(&lower, offset, &mut spans);
            offset += raw.len();
        }
        spans.sort_unstable_by_key(|&(start, end, _)| (start, Reverse(end)));
        let mut out = String::new();
        let mut cursor = 0;
        for (start, end, replacement) in spans {
            if start >= cursor {
                out.push_str(&text[cursor..start]);
                out.push_str(replacement);
            }
            cursor = cursor.max(end);
        }
        out.push_str(&text[cursor..]);
        out
    }
}

type Span = (usize, usize, &'static str);

/// Use the JSON parser for both escaped key spellings and the entire
/// value (including arrays and objects), even inside prefixed log lines.
fn json_values(text: &str, spans: &mut Vec<Span>) {
    let mut skip = 0;
    for (at, _) in text.match_indices('"') {
        if at < skip {
            continue;
        }
        let rest = &text[at..];
        // Even if every character is a unicode escape, the longest key
        // fits in 80 bytes. Bound lookahead on malformed log fragments.
        let prefix = &rest[..rest.floor_char_boundary(80.min(rest.len()))];
        let mut keys = serde_json::Deserializer::from_str(prefix).into_iter::<String>();
        let Some(Ok(key)) = keys.next() else { continue };
        if !matches!(
            key.to_ascii_lowercase().as_str(),
            "token" | "password" | "api_key" | "auth_key" | "authorization" | "cookie" | "secret" | "userkey"
        ) {
            continue;
        }
        let Some(value) = rest[keys.byte_offset()..].trim_start().strip_prefix(':') else { continue };
        let value = value.trim_start();
        let start = text.len() - value.len();
        let mut values = serde_json::Deserializer::from_str(value).into_iter::<IgnoredAny>();
        skip = start
            + if matches!(values.next(), Some(Ok(_))) {
                values.byte_offset()
            } else {
                value.find('\n').unwrap_or(value.len())
            };
        spans.push((start, skip, "\"<redacted>\""));
    }
}

fn before_quote(text: &str) -> &str {
    let mut escaped = false;
    for (index, byte) in text.bytes().enumerate() {
        if byte == b'"' && !escaped {
            return &text[..index];
        }
        escaped = byte == b'\\' && !escaped;
    }
    text
}

fn paths(line: &str, offset: usize, spans: &mut Vec<Span>) {
    let mut skip = 0;
    for (at, _) in line.match_indices('/') {
        if at < skip {
            continue;
        }
        let rest = &line[at..];
        let before = &line[..at];
        let start = if before.ends_with("content:") && rest.starts_with("//") {
            at - "content:".len()
        } else if rest.starts_with("/storage/") || rest.starts_with("/sdcard/") || rest.starts_with("/verso-linked/") {
            at
        } else if rest.starts_with("/books/") {
            before.rfind([' ', '\t', '"', '(', '=', ':', '[']).map_or(0, |i| i + 1)
        } else {
            continue;
        };
        // Spaces and punctuation can belong to a title. Prefer dropping
        // trailing diagnostics to exposing an unquoted filename.
        let path = before_quote(rest);
        skip = at + path.len();
        let name = path.split(['?', '#']).next().unwrap();
        let keep = match crate::library::format::split_name(name).1 {
            Some(
                ext @ ("epub" | "markdown" | "md" | "pdf" | "cbz" | "cbt" | "fb2" | "fb2.zip" | "fbz" | "txt" | "m4b"
                | "m4a" | "mp3" | "opus" | "ogg" | "flac"),
            ) if name.len() == path.len() => ext.len() + 1,
            _ => 0,
        };
        spans.push((offset + start, offset + skip - keep, "<path>"));
    }
}
