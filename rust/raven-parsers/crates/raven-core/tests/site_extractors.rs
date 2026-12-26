use raven_core::{put_int, put_text, run_operation, wire::Reader};

fn extract(op: i32, mode: i32, input: &str) -> Vec<String> {
    let mut request = mode.to_be_bytes().to_vec();
    put_text(&mut request, input);
    let out = run_operation(op, &mut request, 0, 0, false).expect("supported extraction");
    let mut reader = Reader(&out);
    let mut result = Vec::new();
    while !reader.0.is_empty() {
        result.push(reader.text().unwrap().to_owned());
    }
    result
}

#[test]
fn flight_reads_escaped_chunks_without_recursing() {
    let payload = r#"\uD83D\uDE00\x41"#.repeat(140_000);
    let html = format!(r#"self.__next_f.push([1, "{payload}"])self.__next_f.push([1, "unfinished"#);
    assert_eq!(extract(847, 4, &html), ["😀A".repeat(140_000)]);
    let split = r#"self.__next_f.push([1,"\uD83D"])self.__next_f.push([1,"\uDE00"])"#;
    assert_eq!(extract(847, 4, split), ["😀"]);
}

#[test]
fn packed_words_are_replaced_only_once() {
    let raw =
        r#"eval(function(p,a,c,k,e,d){return p}('0 1 10 11 00 x_0',2,4,'1|A||x'.split('|')))"#;
    assert_eq!(extract(848, 1, raw), ["1 A 10 x 00 x_0"]);
    assert!(extract(848, 1, &raw.replace(",2,4", ",2,5")).is_empty());
    let oversized = format!("}}('{}',2,1,'{}')", "0 ".repeat(4096), "a".repeat(4096));
    assert!(extract(848, 0, &oversized).is_empty());
}

#[test]
fn query_preserves_duplicates_and_invalid_percent_encoding_per_field() {
    assert_eq!(
        extract(849, 6, "id=ab%2Fcd&id=+&&bad=+%ZZ&flag"),
        ["id", "ab/cd", "id", " ", "bad", "+%ZZ", "flag", ""]
    );
}

#[test]
fn malformed_and_unknown_frames_are_rejected() {
    for op in 847..=849 {
        let mut data = 99_i32.to_be_bytes().to_vec();
        put_text(&mut data, "test");
        assert!(run_operation(op, &mut data, 0, 0, false).is_none());
        data[..4].copy_from_slice(&0_i32.to_be_bytes());
        put_int(&mut data, 2);
        assert!(run_operation(op, &mut data, 0, 0, false).is_none());
    }
}
