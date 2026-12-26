use super::run;
use crate::{put_int, put_text, wire::Reader};

#[test]
fn disk_scan_validates_prefix_and_never_follows_a_parent_component() {
    let folder = std::env::temp_dir().join(format!("raven-units-{}", std::process::id()));
    std::fs::create_dir_all(&folder).unwrap();
    let file = folder.join("1.json");
    std::fs::write(&file, b"one").unwrap();
    let scan = |name: &str, done: i32, fetched: bool, network: bool| {
        let mut packet = Vec::new();
        put_text(&mut packet, folder.to_str().unwrap());
        put_int(&mut packet, 2);
        put_int(&mut packet, done);
        packet.extend((done as i64 * 3).to_be_bytes());
        put_int(&mut packet, i32::from(fetched));
        put_int(&mut packet, i32::from(network));
        put_int(&mut packet, 2 - done);
        for value in ["1.json", name].into_iter().skip(done as usize) {
            put_text(&mut packet, value);
            packet.extend(3i64.to_be_bytes());
        }
        run(850, &packet).and_then(|reply| Reader(&reply).int())
    };
    assert_eq!(scan("2.json", 0, false, true), Some(2));
    assert_eq!(scan("2.json", 1, false, true), Some(0));
    assert_eq!(scan("2.json", 1, true, true), Some(1));
    assert_eq!(scan("2.json", 1, false, false), Some(4));
    assert_eq!(scan("../1.json", 1, false, true), None);
    std::fs::remove_file(file).unwrap();
    std::fs::remove_dir(folder).unwrap();
}

#[test]
fn resume_requires_same_object_and_contiguous_bytes() {
    use super::audio_transfer::{decide, Action};
    for (status, range, length, matched, expected) in [
        (206, "bytes 3-7/8", 5, true, Action::Append),
        (206, "bytes 3-7/8", 5, false, Action::Restart),
        (206, "bytes 2-7/8", 6, true, Action::Restart),
        (206, "bytes 3-8/9", 6, true, Action::Restart),
        (206, "bytes 3-7/8", 4, true, Action::Restart),
        (206, "bytes 3-4/8", 2, true, Action::Restart),
        (416, "bytes */8", 0, true, Action::Restart),
        (200, "", 8, false, Action::Replace),
        (200, "", 7, true, Action::Reject),
        (403, "", 0, true, Action::Reject),
    ] {
        assert_eq!(decide(status, 3, 8, range, length, matched), expected);
    }
    assert_eq!(decide(416, 8, 8, "bytes */8", 0, true), Action::Complete);
    assert_eq!(decide(416, 8, 8, "bytes */8", 0, false), Action::Restart);
    assert_eq!(decide(206, 0, 8, "bytes 2-7/8", 6, true), Action::Reject);
}
