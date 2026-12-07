use anyhow::{bail, Result};
use crossterm::event::{self, Event, KeyCode, KeyEventKind, KeyModifiers};
use crossterm::terminal::{disable_raw_mode, enable_raw_mode};
use std::io::{self, IsTerminal, Read, Write};

/// Reads a secret (PIN, session cookie, API key) from TTY with bullet masking, without external native deps.
pub fn read_secret(prompt: &str, mask_char: char) -> Result<String> {
    if !io::stdin().is_terminal() {
        let mut buf = String::new();
        io::stdin().read_to_string(&mut buf)?;
        return Ok(buf.trim().to_string());
    }
    let mut stderr = io::stderr();
    write!(stderr, "{}: ", prompt)?;
    stderr.flush()?;

    enable_raw_mode()?;
    let mut value = String::new();
    let res = loop {
        match event::read() {
            Ok(Event::Key(key)) if key.kind == KeyEventKind::Press => match key.code {
                KeyCode::Enter => {
                    write!(stderr, "\r\n")?;
                    stderr.flush()?;
                    break Ok(value);
                }
                KeyCode::Char('c') if key.modifiers.contains(KeyModifiers::CONTROL) => {
                    write!(stderr, "\r\n")?;
                    stderr.flush()?;
                    break Err(anyhow::anyhow!("Cancelled"));
                }
                KeyCode::Esc => {
                    write!(stderr, "\r\n")?;
                    stderr.flush()?;
                    break Err(anyhow::anyhow!("Cancelled"));
                }
                KeyCode::Backspace => {
                    if value.pop().is_some() {
                        write!(stderr, "\x08 \x08")?;
                        stderr.flush()?;
                    }
                }
                KeyCode::Char(c) => {
                    value.push(c);
                    write!(stderr, "{}", mask_char)?;
                    stderr.flush()?;
                }
                _ => {}
            },
            Ok(Event::Paste(pasted)) => {
                let clean = pasted.trim_matches(['\r', '\n']);
                for ch in clean.chars() {
                    value.push(ch);
                    write!(stderr, "{}", mask_char)?;
                }
                stderr.flush()?;
            }
            Ok(_) => {}
            Err(e) => break Err(e.into()),
        }
    };
    let _ = disable_raw_mode();
    res
}

pub fn confirm(prompt: &str, auto_yes: bool, non_interactive: bool) -> Result<bool> {
    if auto_yes {
        return Ok(true);
    }
    if non_interactive || !io::stdin().is_terminal() {
        bail!("Confirmation required. Pass --yes to confirm non-interactively.");
    }
    let mut stderr = io::stderr();
    write!(stderr, "{} [y/N]: ", prompt)?;
    stderr.flush()?;
    let mut line = String::new();
    io::stdin().read_line(&mut line)?;
    Ok(matches!(
        line.trim().to_ascii_lowercase().as_str(),
        "y" | "yes" | "b" | "beli" | "bəli" | "e" | "evet" | "д" | "да"
    ))
}

pub fn read_secret_source(
    prompt_label: &str,
    from_file: Option<&std::path::Path>,
    from_stdin: bool,
    non_interactive: bool,
) -> Result<String> {
    if let Some(path) = from_file {
        let raw = std::fs::read_to_string(path)?;
        let trimmed = raw.trim().to_string();
        if trimmed.is_empty() {
            bail!("File {:?} is empty", path);
        }
        return Ok(trimmed);
    }
    if from_stdin || !io::stdin().is_terminal() {
        let mut buf = String::new();
        io::stdin().read_to_string(&mut buf)?;
        let trimmed = buf.trim().to_string();
        if trimmed.is_empty() {
            bail!("No input received from stdin");
        }
        return Ok(trimmed);
    }
    if non_interactive {
        bail!("Secret required. Use --from-file or --stdin in non-interactive mode.");
    }
    let val = read_secret(prompt_label, '•')?;
    if val.trim().is_empty() {
        bail!("Empty input");
    }
    Ok(val.trim().to_string())
}
