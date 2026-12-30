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
