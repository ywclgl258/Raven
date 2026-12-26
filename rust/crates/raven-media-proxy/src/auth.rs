use std::fmt;

use http::header::AUTHORIZATION;
use http::Request;
use rand::rngs::OsRng;
use rand::RngCore;
use subtle::ConstantTimeEq;

use crate::error::ProxyError;

/// Length of the raw random token in bytes (256 bits).
pub const TOKEN_BYTES: usize = 32;

/// Length of the lowercase hexadecimal token string.
pub const TOKEN_HEX_LEN: usize = TOKEN_BYTES * 2;

/// Ephemeral 256-bit loopback proxy authentication token.
///
/// Verified strictly in constant time via [`subtle::ConstantTimeEq`].
/// Missing or mismatched tokens always fail closed with HTTP `403 Forbidden`.
#[derive(Clone)]
pub struct ProxyToken {
    hex: String,
}

impl ProxyToken {
    /// Generates a fresh 256-bit token from the OS CSPRNG.
    pub fn generate() -> Self {
        let mut raw = [0u8; TOKEN_BYTES];
        OsRng.fill_bytes(&mut raw);
        Self {
            hex: hex::encode(raw),
        }
    }

    /// Parses an existing 64-character hexadecimal token (case-insensitive on input, stored lowercase).
    pub fn from_hex(candidate: &str) -> Option<Self> {
        if candidate.len() != TOKEN_HEX_LEN {
            return None;
        }
        let decoded = hex::decode(candidate).ok()?;
        if decoded.len() != TOKEN_BYTES {
            return None;
        }
        Some(Self {
            hex: hex::encode(decoded),
        })
    }

    /// Returns the 64-character lowercase hexadecimal representation.
    pub fn as_str(&self) -> &str {
        &self.hex
    }

    /// Verifies `candidate` in constant time.
    pub fn verify(&self, candidate: &str) -> bool {
        bool::from(self.hex.as_bytes().ct_eq(candidate.as_bytes()))
    }

    /// Extracts and verifies the proxy token from an incoming HTTP request.
    pub fn verify_request<B>(&self, request: &Request<B>) -> Result<(), ProxyError> {
        let Some(candidate) = extract_token_from_request(request) else {
            return Err(ProxyError::Unauthorized(
                "Missing proxy authentication token".to_owned(),
            ));
        };
        if !self.verify(&candidate) {
            return Err(ProxyError::Unauthorized(
                "Invalid proxy authentication token".to_owned(),
            ));
        }
        Ok(())
    }
}

impl fmt::Debug for ProxyToken {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str("ProxyToken([REDACTED])")
    }
}

/// Extracts a proxy token from either `Authorization: Bearer <token>` or `?token=<token>`.
///
/// If an `Authorization` header with the `Bearer` scheme is present, its trimmed value is
/// returned immediately (so an invalid Bearer header fails closed instead of falling back to query).
pub fn extract_token_from_request<B>(request: &Request<B>) -> Option<String> {
    if let Some(auth_value) = request.headers().get(AUTHORIZATION) {
        if let Ok(raw) = auth_value.to_str() {
            if raw.len() >= 7 && raw[..7].eq_ignore_ascii_case("bearer ") {
                return Some(raw[7..].trim().to_owned());
            }
        }
    }

    let query = request.uri().query()?;
    url::form_urlencoded::parse(query.as_bytes())
        .find(|(key, _)| key == "token")
        .map(|(_, value)| value.into_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn token_is_256_bit_lowercase_hex_and_redacted_in_debug() {
        let tok = ProxyToken::generate();
        assert_eq!(tok.as_str().len(), 64);
        assert!(tok
            .as_str()
            .chars()
            .all(|c| c.is_ascii_hexdigit() && !c.is_ascii_uppercase()));
        assert_eq!(format!("{tok:?}"), "ProxyToken([REDACTED])");
        assert!(tok.verify(tok.as_str()));
        assert!(!tok.verify(&tok.as_str()[..63]));
        assert!(!tok.verify(""));
        let mut wrong = tok.as_str().to_owned();
        let last = if wrong.ends_with('0') { '1' } else { '0' };
        wrong.pop();
        wrong.push(last);
        assert!(!tok.verify(&wrong));
    }

    #[test]
    fn extract_token_supports_bearer_and_query_and_fails_closed_on_bad_bearer() {
        let tok = ProxyToken::generate();

        let req_bearer = Request::builder()
            .uri("/stream/video1")
            .header(AUTHORIZATION, format!("Bearer {}", tok.as_str()))
            .body(())
            .unwrap();
        assert!(tok.verify_request(&req_bearer).is_ok());

        let req_query = Request::builder()
            .uri(format!("/stream/video1?token={}", tok.as_str()))
            .body(())
            .unwrap();
        assert!(tok.verify_request(&req_query).is_ok());

        let req_bad_bearer = Request::builder()
            .uri(format!("/stream/video1?token={}", tok.as_str()))
            .header(AUTHORIZATION, "Bearer wrong")
            .body(())
            .unwrap();
        assert!(tok.verify_request(&req_bad_bearer).is_err());

        let req_missing = Request::builder().uri("/stream/video1").body(()).unwrap();
        assert!(tok.verify_request(&req_missing).is_err());
    }
}
