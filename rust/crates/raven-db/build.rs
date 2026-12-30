fn main() {
    let schema = "../../../core/database/schemas/com.raven.app.core.database.RavenDatabase/20.json";
    println!("cargo:rerun-if-changed={schema}");
    let database: serde_json::Value =
        serde_json::from_slice(&std::fs::read(schema).expect("Room 20.json")).expect("Room schema");
    let db = &database["database"];
    assert_eq!(db["version"], 20);
    let identity = db["identityHash"].as_str().expect("Room identity");
    assert!(identity.len() == 32 && identity.bytes().all(|c| c.is_ascii_hexdigit()));
    // Migrations can leave columns in a different order. Compare the declared
    // columns by name, without relying on the position of a legacy field.
    let mut tables = String::from("&[");
    for entity in db["entities"].as_array().expect("Room entities") {
        let table = entity["tableName"].as_str().expect("Room table");
        let columns: Vec<_> = entity["fields"]
            .as_array()
            .expect("Room fields")
            .iter()
            .map(|f| f["columnName"].as_str().expect("Room column"))
            .collect();
        tables.push_str(&format!("({table:?}, &{columns:?}),"));
    }
    tables.push(']');
    let out =
        std::path::PathBuf::from(std::env::var_os("OUT_DIR").expect("Cargo output directory"));
    std::fs::write(out.join("room_v20.rs"), tables).expect("write v20 table contract");
    println!("cargo:rustc-env=RAVEN_ROOM_V20_IDENTITY={identity}");
}
