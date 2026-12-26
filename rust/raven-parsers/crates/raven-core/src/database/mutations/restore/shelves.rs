use super::*;

const LATER: &str = "watch-later";
const DEFAULT_NAME: &str = "稍后看";
const MAX_ITEMS: usize = 50_000;

pub(super) struct Parents {
    pub(super) rows: Vec<Row>,
    modified: HashMap<String, [i64; 2]>,
}

pub(super) fn parents(mut rows: Vec<Row>, mut incoming: Vec<Row>, now: i64) -> Option<Parents> {
    rows.retain(|r| present(&r[0]).is_some());
    incoming.retain(|r| present(&r[0]).is_some());
    if !rows.iter().any(|row| string(&row[0]) == Some(LATER)) {
        rows.insert(
            0,
            vec![
                Value::Text(LATER.into()),
                Value::Text(DEFAULT_NAME.into()),
                Value::Text(String::new()),
                Value::Integer(0),
                Value::Integer(1),
                Value::Null,
                Value::Integer(now),
                Value::Integer(now),
                Value::Integer(0),
            ],
        );
    }
    if rows.len() > 1000 {
        return None;
    }
    let local = rows.len();
    rows.append(&mut incoming);
    let mut data = header(1000, local, rows.len());
    let mut keys = HashMap::new();
    let mut modified = HashMap::<String, [i64; 2]>::new();
    for (i, row) in rows.iter().enumerate() {
        let id = string(&row[0])?;
        modified.entry(id.into()).or_default()[usize::from(i >= local)] = integer(&row[7])?;
        put_int(&mut data, key(&mut keys, id));
        put_int(&mut data, i32::from(id == LATER));
        let pristine = id == LATER
            && present(&row[2]).is_none()
            && present(&row[5]).is_none()
            && integer(&row[3])? == 0
            && string(&row[1])? == DEFAULT_NAME;
        put_int(&mut data, i32::from(pristine));
        for col in [3, 4, 8] {
            put_int(&mut data, integer(&row[col])? as i32);
        }
        for col in [6, 7] {
            data.extend(integer(&row[col])?.to_be_bytes());
        }
    }
    let plan = crate::merge::run(405, &data)?;
    let mut r = Reader(&plan);
    let mut selected = Vec::new();
    while !r.0.is_empty() {
        let mut row = std::mem::take(&mut rows[index(&mut r)?]);
        if r.int()? != 0 && present(&row[1]).is_none() {
            row[1] = Value::Text(DEFAULT_NAME.into());
        }
        if present(&row[5]).is_none() {
            row[5] = Value::Null;
        }
        for col in [4, 8] {
            row[col] = Value::Integer(r.int()?.into());
        }
        for col in [6, 7] {
            row[col] = Value::Integer(r.long()?);
        }
        selected.push(row);
    }
    Some(Parents {
        rows: selected,
        modified,
    })
}

fn grouped(rows: Vec<Row>) -> Option<HashMap<String, Vec<Row>>> {
    let mut groups = HashMap::<String, Vec<Row>>::new();
    for row in rows {
        if present(&row[2]).is_some() {
            groups.entry(string(&row[0])?.into()).or_default().push(row);
        }
    }
    Some(groups)
}

pub(super) fn apply(
    db: &Sqlite,
    parents: Parents,
    local: Vec<Row>,
    incoming: Vec<Row>,
) -> Option<i32> {
    let mut local = grouped(local)?;
    let mut incoming = grouped(incoming)?;
    db.execute("DELETE FROM shelf_items", []).ok()?;
    db.execute("DELETE FROM shelves", []).ok()?;
    let mut insert_parent = db.prepare(&SHELVES.insert(false).sql).ok()?;
    let mut insert_child = db.prepare(&ITEMS.insert(false).sql).ok()?;
    let mut total = 0;
    for mut parent in parents.rows {
        let id = string(&parent[0])?;
        let mut rows = local.remove(id).unwrap_or_default();
        let first = rows.len();
        rows.extend(incoming.remove(id).unwrap_or_default());
        let hidden = integer(&parent[8])? != 0;
        let kept = merge(&mut rows, first, *parents.modified.get(id)?, hidden)?;
        if let Some(cover) = present(&parent[5]) {
            if !kept.iter().any(|&i| {
                string(&rows[i][1])
                    .and_then(|site| cover.strip_prefix(site))
                    .and_then(|s| s.strip_prefix(':'))
                    == string(&rows[i][2])
            }) {
                parent[5] = Value::Null;
            }
        }
        insert_parent.execute(params_from_iter(&parent)).ok()?;
        for i in kept {
            insert_child.execute(params_from_iter(&rows[i])).ok()?;
            total += 1;
        }
    }
    Some(total)
}

fn merge(rows: &mut [Row], local: usize, modified: [i64; 2], hidden: bool) -> Option<Vec<usize>> {
    let mut data = header(MAX_ITEMS as i32, local, rows.len());
    for time in modified {
        data.extend(time.to_be_bytes());
    }
    let mut keys = HashMap::new();
    for row in rows.iter() {
        put_int(
            &mut data,
            key(&mut keys, (string(&row[1])?, string(&row[2])?)),
        );
        put_int(&mut data, integer(&row[7])? as i32);
        data.extend(integer(&row[8])?.to_be_bytes());
        put_int(&mut data, integer(&row[9])? as i32);
        timestamp(&mut data, &row[12])?;
    }
    // Op 65 truncates public shelves. Losing a private membership would make
    // the same media visible via other collections after the transaction.
    if hidden && keys.len() > MAX_ITEMS {
        return None;
    }
    let plan = crate::merge::run(65, &data)?;
    let mut r = Reader(&plan);
    let mut kept = Vec::new();
    while !r.0.is_empty() {
        let i = index(&mut r)?;
        let other = r.int()?;
        if other >= 0 {
            for col in [6, 10, 11] {
                if rows[i][col] == Value::Null || col == 6 && present(&rows[i][col]).is_none() {
                    rows[i][col] = rows[other as usize][col].clone();
                }
            }
        }
        rows[i][7] = Value::Integer(kept.len() as i64);
        rows[i][8] = Value::Integer(r.long()?);
        rows[i][9] = Value::Integer(r.int()?.into());
        rows[i][12] = read_timestamp(&mut r)?;
        kept.push(i);
    }
    Some(kept)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn shelf(id: &str, hidden: bool) -> Row {
        vec![
            Value::Text(id.into()),
            Value::Text(id.into()),
            Value::Text(String::new()),
            Value::Integer(i64::from(!hidden)),
            Value::Integer(i64::from(id == LATER)),
            Value::Null,
            Value::Integer(1),
            Value::Integer(1),
            Value::Integer(i64::from(hidden)),
        ]
    }

    #[test]
    fn private_shelf_reserves_capacity_before_pinned_public_imports() {
        let mut local = vec![shelf(LATER, false)];
        local.extend((1..999).map(|id| shelf(&id.to_string(), false)));
        let incoming = vec![shelf("pinned", false), shelf("private", true)];
        let full = parents(local.clone(), incoming.clone(), 1).unwrap();
        assert_eq!(full.rows.len(), 1000);
        assert!(full.rows.iter().any(|r| string(&r[0]) == Some("private")));
        local.push(shelf("last", false));
        assert!(parents(local, incoming, 1).is_none());
    }

    #[test]
    fn private_shelf_capacity_counts_distinct_media_across_both_snapshots() {
        let mut rows = (0..=50_000)
            .map(|i| {
                let mut row = vec![Value::Null; 13];
                row[1] = Value::Text("demo".into());
                row[2] = Value::Text(i.to_string());
                row[7] = Value::Integer(i);
                row[8] = Value::Integer(1);
                row[9] = Value::Integer(0);
                row
            })
            .collect::<Vec<_>>();
        assert!(merge(&mut rows, 50_000, [1, 2], true).is_none());
        assert_eq!(
            merge(&mut rows, 50_000, [1, 2], false).unwrap().len(),
            50_000
        );
        rows[50_000][2] = Value::Text("0".into());
        assert_eq!(
            merge(&mut rows, 50_000, [1, 2], true).unwrap().len(),
            50_000
        );
    }
}
