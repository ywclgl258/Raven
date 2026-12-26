use super::*;
use std::cmp::Reverse;

pub(super) fn resolve(
    db: &Sqlite,
    rows: &mut [Row],
    local: usize,
    kind: i32,
) -> Option<Vec<usize>> {
    if kind == 514 {
        return images(db, rows, local);
    }
    let time = kind == 513;
    let local_ids: HashSet<String> = rows[..local]
        .iter()
        .filter_map(|row| string(&row[0]).map(str::to_owned))
        .collect();
    let source: Vec<_> = (0..rows.len())
        .filter(|&i| !time || present(&rows[i][0]).is_some())
        .collect();
    let mut data = header(
        source.len() as i32,
        source.partition_point(|&i| i < local),
        source.len(),
    );
    let fields = if time { [8, 9, 5] } else { [9, 5, 5] };
    let mut keys = HashMap::new();
    let mut identities = Vec::with_capacity(source.len());
    for &i in &source {
        let row = &rows[i];
        let id = if time {
            (trimmed(string(&row[0])?), "", 0)
        } else {
            (string(&row[1])?, string(&row[2])?, integer(&row[6])?)
        };
        let token = key(&mut keys, id);
        identities.push(token);
        put_int(&mut data, token);
        data.extend(integer(&row[10])?.to_be_bytes());
        put_int(&mut data, mask(row, &fields[..if time { 3 } else { 2 }]));
        data.extend(integer(&row[7])?.to_be_bytes());
    }
    let plan = crate::merge::run(67, &data)?;
    let mut r = Reader(&plan);
    let mut selected = Vec::new();
    while !r.0.is_empty() {
        let i = source[index(&mut r)?];
        for (slot, field) in fields.iter().enumerate() {
            let j = source[index(&mut r)?];
            if time || slot != 2 {
                rows[i][*field] = rows[j][*field].clone();
            }
        }
        rows[i][7] = Value::Integer(r.long()?);
        selected.push(i);
    }
    if time {
        let annotated = selected.len();
        selected.extend((0..rows.len()).filter(|&i| present(&rows[i][0]).is_none()));
        let mut data = header(5_000, annotated, selected.len());
        let mut keys = HashMap::new();
        for &i in &selected {
            let row = &rows[i];
            let id = (
                string(&row[1])?,
                string(&row[2])?,
                integer(&row[6])?,
                string(&row[8])?,
                string(&row[9])?,
            );
            put_int(&mut data, key(&mut keys, id));
            data.extend(integer(&row[10])?.to_be_bytes());
            put_int(
                &mut data,
                i32::from(present(&row[0]).is_some_and(|s| local_ids.contains(s))),
            );
        }
        selected = indices(406, &data)?
            .into_iter()
            .map(|i| selected[i])
            .collect();
    } else {
        selected.sort_by_key(|&i| Reverse(integer(&rows[i][10])));
        reserve_local_ids(rows, local, &selected, &identities);
    }
    assign_ids(db, rows, &selected)?;
    keep_local(selected, 50_000, |i| {
        string(&rows[i][0]).is_some_and(|s| local_ids.contains(s))
    })
}

fn images(db: &Sqlite, rows: &mut [Row], local: usize) -> Option<Vec<usize>> {
    let mut data = header(20_000, local, rows.len());
    let mut pages = HashMap::new();
    let mut ids = HashMap::new();
    let mut local_pages = HashSet::new();
    for (i, row) in rows.iter().enumerate() {
        let page = key(
            &mut pages,
            (string(&row[1])?, string(&row[2])?, integer(&row[6])?.max(1)),
        );
        if i < local {
            local_pages.insert(page);
        }
        put_int(&mut data, page);
        put_int(&mut data, present(&row[0]).map_or(-1, |s| key(&mut ids, s)));
        data.extend(integer(&row[7])?.to_be_bytes());
        put_int(&mut data, mask(row, &[3, 4, 5]));
        put_int(&mut data, i32::from(local_pages.contains(&page)));
    }
    let plan = crate::merge::run(402, &data)?;
    let mut r = Reader(&plan);
    let mut kept = Vec::new();
    while !r.0.is_empty() {
        let i = index(&mut r)?;
        for field in 3..=5 {
            rows[i][field] = rows[index(&mut r)?][field].clone();
        }
        let id = r.int()?;
        rows[i][0] = if id < 0 {
            Value::Null
        } else {
            rows[id as usize][0].clone()
        };
        rows[i][6] = Value::Integer(integer(&rows[i][6])?.max(1));
        kept.push(i);
    }
    assign_ids(db, rows, &kept)?;
    Some(kept)
}

// A newer foreign row may win on content but must not take another local
// record's primary key. Reuse its own allocated id when replaying a collision.
pub(super) fn reserve_local_ids(
    rows: &mut [Row],
    local: usize,
    kept: &[usize],
    identities: &[i32],
) {
    let original: HashMap<_, _> = (0..local)
        .filter_map(|i| present(&rows[i][0]).map(|id| (id.to_owned(), identities[i])))
        .collect();
    let existing: HashMap<_, _> = (0..local).map(|i| (identities[i], i)).collect();
    for &i in kept {
        let id = present(&rows[i][0]);
        if id.is_none()
            || id
                .and_then(|id| original.get(id))
                .is_some_and(|&owner| owner != identities[i])
        {
            rows[i][0] = existing
                .get(&identities[i])
                .map_or(Value::Null, |&j| rows[j][0].clone());
        }
    }
}

// Only anonymous legacy rows and collisions need fresh, local UUIDs.
pub(super) fn assign_ids(db: &Sqlite, rows: &mut [Row], kept: &[usize]) -> Option<()> {
    let mut used = HashSet::new();
    for &i in kept {
        if present(&rows[i][0]).is_some_and(|id| used.insert(id.to_owned())) {
            continue;
        }
        let id: String = db
            .query_row("SELECT lower(hex(randomblob(16)))", [], |r| r.get(0))
            .ok()?;
        let uuid = format!(
            "{}-{}-4{}-{}{}-{}",
            &id[..8],
            &id[8..12],
            &id[13..16],
            char::from(b"89ab"[usize::from(id.as_bytes()[16] & 3)]),
            &id[17..20],
            &id[20..]
        );
        if !used.insert(uuid.clone()) {
            return None;
        }
        rows[i][0] = Value::Text(uuid);
    }
    Some(())
}

pub(super) fn keep_local(
    selected: Vec<usize>,
    limit: usize,
    local: impl Fn(usize) -> bool,
) -> Option<Vec<usize>> {
    if selected.len() <= limit {
        return Some(selected);
    }
    let mut data = Vec::new();
    put_int(&mut data, limit as i32);
    put_int(&mut data, selected.len() as i32);
    for &i in &selected {
        put_int(&mut data, i32::from(local(i)));
    }
    Some(
        indices(62, &data)?
            .into_iter()
            .map(|i| selected[i])
            .collect(),
    )
}
