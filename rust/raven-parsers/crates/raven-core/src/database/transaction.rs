//! Transaction orchestration around the host Room handle. No raw database pointer,
//! secondary connection or reference to the coroutine crosses this boundary.
use super::maintenance_sql;

#[derive(Debug, PartialEq)]
pub enum Step<'a> {
    Begin,
    Sql(&'a str),
    Work,
    Successful,
    End,
}

pub fn transaction(bulk: bool, mut call: impl FnMut(Step<'_>) -> Option<()>) -> Option<()> {
    call(Step::Begin)?;
    // The schema changes are transactional too. On failure SQLite rolls back the
    // trigger drops together with the data, without running more DDL on a failed DB.
    let outcome = (|| {
        if bulk {
            for sql in maintenance_sql(13)? {
                call(Step::Sql(&sql))?;
            }
        }
        call(Step::Work)?;
        if bulk {
            for action in [14, 12] {
                for sql in maintenance_sql(action)? {
                    call(Step::Sql(&sql))?;
                }
            }
        }
        call(Step::Successful)
    })();
    // Room ends without a success mark on any error. Only the outermost end
    // releases the SQLite connection and refreshes Room invalidation observers.
    call(Step::End)?;
    outcome
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn failures_before_success_end_without_a_commit() {
        for bulk in [false, true] {
            let mut trace = Vec::new();
            assert!(transaction(bulk, |step| {
                trace.push(format!("{step:?}"));
                Some(())
            })
            .is_some());
            assert_eq!(trace.first().unwrap(), "Begin");
            assert_eq!(trace[trace.len() - 2], "Successful");
            assert_eq!(trace.last().unwrap(), "End");
            assert_eq!(
                trace.iter().position(|s| s == "Work"),
                Some(if bulk { 43 } else { 1 })
            );
            assert_eq!(trace.len(), if bulk { 103 } else { 4 });
            for failed in 0..trace.len() {
                let mut calls = Vec::new();
                let result = transaction(bulk, |step| {
                    calls.push(format!("{step:?}"));
                    (calls.len() != failed + 1).then_some(())
                });
                assert!(result.is_none());
                let mut expected = trace[..=failed].to_vec();
                if failed > 0 && failed + 1 < trace.len() {
                    expected.push("End".into());
                }
                assert_eq!(calls, expected);
            }
        }
    }
}
