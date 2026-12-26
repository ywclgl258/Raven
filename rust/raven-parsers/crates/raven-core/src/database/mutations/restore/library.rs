use super::*;
use crate::{dictionary, text::script};

pub(super) fn normalize(rows: &mut Vec<Row>, kind: i32) -> Option<()> {
    for row in rows.iter_mut() {
        if kind == 518 {
            let term = script(trimmed(string(&row[1])?), false);
            let normalized = term
                .split(|c: char| {
                    if cfg!(target_os = "android") {
                        c.is_whitespace()
                    } else {
                        matches!(c, ' ' | '\t'..='\r')
                    }
                })
                .filter(|s| !s.is_empty())
                .collect::<Vec<_>>()
                .join(" ")
                .to_lowercase();
            row[1] = Value::Text(normalized);
        } else {
            let (embedded, bare) = dictionary::split(string(&row[2])?);
            let ns = trimmed(string(&row[1])?).to_lowercase();
            let bare = trimmed(bare.strip_prefix('-').unwrap_or(bare));
            let slug = dictionary::normalized(&script(bare, false), true)?;
            row[0] = Value::Text("USER_CUSTOM".into());
            row[1] = Value::Text(if ns.is_empty() { embedded } else { ns });
            row[2] = Value::Text(slug);
            for value in &mut row[3..=4] {
                *value = Value::Text(trimmed(string(value)?).into());
            }
            row[5] = Value::Integer(integer(&row[5])?.max(0));
        }
    }
    rows.retain(|row| {
        if kind == 518 {
            present(&row[1]).is_some()
        } else {
            present(&row[2]).is_some() && present(&row[3]).is_some()
        }
    });
    Some(())
}

pub(super) fn resolve(
    db: &Sqlite,
    rows: &mut [Row],
    local: usize,
    kind: i32,
) -> Option<Vec<usize>> {
    match kind {
        515 | 516 => subscriptions(rows, local, kind == 516),
        519 | 520 => {
            let mut keys = HashMap::new();
            let mut data = Vec::new();
            put_int(&mut data, rows.len() as i32);
            for row in rows {
                let media = if kind == 520 {
                    present(&row[1]).unwrap_or("")
                } else {
                    ""
                };
                put_int(&mut data, key(&mut keys, (string(&row[0])?, media)));
            }
            indices(407, &data)
        }
        511 | 521 => {
            let mut keys = HashMap::new();
            let smart = kind == 511;
            let mut data = header(
                if smart { 1000 } else { rows.len() as i32 },
                local,
                rows.len(),
            );
            let mut local_keys = HashSet::new();
            for (i, row) in rows.iter().enumerate() {
                let identity = if smart {
                    (string(&row[0])?, "")
                } else {
                    (string(&row[1])?, string(&row[2])?)
                };
                if i < local {
                    local_keys.insert(identity);
                }
                put_int(&mut data, key(&mut keys, identity));
                data.extend(integer(&row[if smart { 6 } else { 5 }])?.to_be_bytes());
                if smart {
                    put_int(&mut data, integer(&row[5])? as i32);
                }
            }
            if smart {
                return indices(404, &data);
            }
            let mut kept = indices(403, &data)?;
            kept.sort_by(|&i, &j| {
                let cmp = |n: usize| {
                    string(&rows[i][n])
                        .unwrap_or_default()
                        .encode_utf16()
                        .cmp(string(&rows[j][n]).unwrap_or_default().encode_utf16())
                };
                integer(&rows[j][5])
                    .cmp(&integer(&rows[i][5]))
                    .then_with(|| cmp(1))
                    .then_with(|| cmp(2))
            });
            bookmarks::keep_local(kept, 50_000, |i| {
                local_keys.contains(&(
                    string(&rows[i][1]).unwrap_or_default(),
                    string(&rows[i][2]).unwrap_or_default(),
                ))
            })
        }
        517 | 518 | 653 => {
            let mut keys = HashMap::new();
            let mut identities = Vec::new();
            let mut sites = HashMap::new();
            let mut data = header(if kind == 517 { 1000 } else { 10_000 }, local, rows.len());
            for row in rows.iter() {
                let identity = match kind {
                    517 => (string(&row[0])?, "", "", ""),
                    518 => (string(&row[0])?, string(&row[1])?, "", ""),
                    _ => (
                        string(&row[1])?,
                        string(&row[2])?,
                        string(&row[4])?,
                        string(&row[5])?,
                    ),
                };
                let token = key(&mut keys, identity);
                if kind == 653 {
                    identities.push(token);
                }
                put_int(&mut data, token);
                match kind {
                    517 => {
                        data.extend(integer(&row[9])?.to_be_bytes());
                        timestamp(&mut data, &row[10])?;
                    }
                    518 => {
                        put_int(&mut data, key(&mut sites, identity.0));
                        data.extend(integer(&row[2])?.to_be_bytes());
                    }
                    _ => {
                        data.extend(integer(&row[7])?.to_be_bytes());
                        put_int(&mut data, integer(&row[8])? as i32);
                    }
                }
            }
            let op = match kind {
                517 => 66,
                518 => 69,
                _ => 61,
            };
            let plan = crate::merge::run(op, &data)?;
            let mut r = Reader(&plan);
            let mut kept = Vec::new();
            while !r.0.is_empty() {
                let i = index(&mut r)?;
                match kind {
                    517 => {
                        rows[i][9] = Value::Integer(r.long()?);
                        rows[i][10] = read_timestamp(&mut r)?;
                    }
                    518 => rows[i][2] = Value::Integer(r.long()?),
                    _ => rows[i][8] = Value::Integer(r.int()?.into()),
                }
                kept.push(i);
            }
            if kind == 653 {
                bookmarks::reserve_local_ids(rows, local, &kept, &identities);
                bookmarks::assign_ids(db, rows, &kept)?;
            }
            Some(kept)
        }
        _ => None,
    }
}

fn subscriptions(rows: &mut [Row], local: usize, series: bool) -> Option<Vec<usize>> {
    let mut data = header(5000, local, rows.len());
    put_int(&mut data, if series { 10_000 } else { 0 });
    let mut sites = HashMap::new();
    let mut keys = HashMap::new();
    let mut chapters = Vec::new();
    let times = if series { [6, 9, 10] } else { [7, 8, 9] };
    for row in rows.iter() {
        let id = string(&row[1])?;
        let scope = if series { "" } else { string(&row[2])? };
        put_int(&mut data, key(&mut keys, (id.to_owned(), scope.to_owned())));
        put_int(&mut data, key(&mut sites, string(&row[0])?));
        put_int(&mut data, if series { 0 } else { integer(&row[5])? as i32 });
        let flags = if series {
            mask(row, &[2, 3, 4])
        } else {
            let fields = mask(row, &[3, 4, 3]);
            if string(&row[3])? == id {
                fields & !1
            } else {
                fields
            }
        };
        put_int(&mut data, flags);
        data.extend(integer(&row[if series { 5 } else { 6 }])?.to_be_bytes());
        for col in times {
            timestamp(&mut data, &row[col])?;
        }
        if series {
            put_int(&mut data, integer(&row[8])? as i32);
            let seen: Vec<String> = serde_json::from_str(string(&row[7])?).ok()?;
            put_int(&mut data, seen.len() as i32);
            for chapter in seen {
                put_int(&mut data, key(&mut keys, (chapter.clone(), String::new())));
                chapters.push(chapter);
            }
        }
    }
    let plan = crate::merge::run(if series { 401 } else { 400 }, &data)?;
    let mut r = Reader(&plan);
    let mut kept = Vec::new();
    while !r.0.is_empty() {
        let i = index(&mut r)?;
        if series {
            for col in 2..=4 {
                rows[i][col] = rows[index(&mut r)?][col].clone();
            }
        } else {
            let label = r.int()?;
            rows[i][3] = if label < 0 {
                rows[i][1].clone()
            } else {
                rows[label as usize][3].clone()
            };
            rows[i][4] = rows[index(&mut r)?][4].clone();
            rows[i][5] = Value::Integer(r.int()?.into());
        }
        rows[i][if series { 5 } else { 6 }] = Value::Integer(r.long()?);
        for col in times {
            rows[i][col] = read_timestamp(&mut r)?;
        }
        if series {
            rows[i][8] = Value::Integer(r.int()?.into());
            let seen = (0..r.count()?)
                .map(|_| chapters.get(index(&mut r)?))
                .collect::<Option<Vec<_>>>()?;
            rows[i][7] = Value::Text(serde_json::to_string(&seen).ok()?);
        }
        kept.push(i);
    }
    Some(kept)
}
