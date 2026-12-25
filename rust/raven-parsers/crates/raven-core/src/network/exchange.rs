//! Request policy for the synchronous OkHttp exchange adapter. Only opaque
//! operations touch a URL, user-supplied headers or a request body.
pub const MAX_POLICY: usize = 128;

#[cfg(test)]
mod tests {
    use super::*;
    use crate::network::{policy, Plan};
    use crate::wire::Reader;
    use crate::{put_int, put_text};

    #[test]
    fn account_writes_are_one_shot_and_never_cached() {
        for action in ["POST", "PUT", "DELETE"] {
            let mut data = Vec::new();
            put_text(&mut data, "API");
            put_text(&mut data, action);
            for v in [1, 1, 0, 0, 1, 1, 0, 0, 1] {
                put_int(&mut data, v);
            }
            data.extend(1234i64.to_be_bytes());
            data.extend(456i64.to_be_bytes());
            assert!(data.len() <= MAX_POLICY);
            assert_eq!(
                policy(Reader(&data)).unwrap(),
                Plan {
                    method: action,
                    variant: "apiNoRedirect".into(),
                    single: true,
                    no_store: true,
                    has_body: true,
                    one_shot: true,
                    limit: 1234,
                    timeout: 456,
                    public_read: false,
                    allow_range: false,
                }
            );
            for i in 0..data.len() {
                assert!(policy(Reader(&data[..i])).is_none());
            }
        }
    }
}
