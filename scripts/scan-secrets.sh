#!/usr/bin/env bash
set -euo pipefail

# Repository credential guard (AGENTS.md section 3.4.4: credentials must never enter the repo).
# Scans tracked files for committed secrets and for credential material that must stay outside
# the repository. Runs without third-party actions so the gate works offline and on every PR.

cd "$(git rev-parse --show-toplevel)"

failures=0
report() {
    echo "SECRET_SCAN: $1" >&2
    failures=$((failures + 1))
}

# Credential material that must never live inside the repository.
while IFS= read -r file; do
    case "$file" in
        *.example|*.template|*.sample) continue ;;
        *.jks|*.keystore|*.p12|*.pfx|signing.properties|*/signing.properties|.env|*/.env|.env.*|*/.env.*|id_rsa|*/id_rsa|id_rsa.pub|*/id_rsa.pub)
            report "forbidden credential file committed: $file"
            ;;
    esac
done < <(git ls-files)

# Text that only looks like a credential (documentation samples, placeholders).
allow='(example|placeholder|changeme|change_me|replace[_-]?me|dummy|fake|sample|notreal|synthetic|your[_-]|<[a-z_ -]+>|\*\*\*|redacted)'

scan() {
    local pattern="$1"
    shift
    while IFS= read -r hit; do
        [ -z "$hit" ] && continue
        echo "$hit" | grep -Eiq "$allow" && continue
        report "$hit"
    done < <(git grep -nIiE -e "$pattern" "$@" || true)
}

# Private key material. Test sources legitimately embed synthetic key headers, so they are excluded;
# provider issued tokens are still scanned everywhere, including test sources.
scan '-----BEGIN (RSA |EC |DSA |OPENSSH |PGP )?PRIVATE KEY-----' -- . ':(exclude)*/src/test/*' ':(exclude)*/src/androidTest/*'

scan 'gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z\-_]{35}|xox[baprs]-[A-Za-z0-9-]{10,}|AAAA[A-Za-z0-9_-]{7}:[A-Za-z0-9_-]{140}|sk_(live|test)_[0-9a-zA-Z]{20,}|SK[0-9a-fA-F]{32}' -- .

# Generic "password = literal" assignments inside build and source files. Unit test fixtures hold
# deliberate fake credentials, so they are excluded from this heuristic.
scan '(password|passwd|secret|api[_-]?key|auth[_-]?token)[[:space:]]*[:=][[:space:]]*"[^"]{8,}"' -- '*.kt' '*.kts' '*.java' '*.xml' '*.yml' '*.yaml' '*.sh' '*.ps1' '*.gradle' ':(exclude)*/src/test/*' ':(exclude)*/src/androidTest/*'

if [ "$failures" -gt 0 ]; then
    echo "Secret scan failed with $failures finding(s). Remove the credential material and rotate it." >&2
    exit 1
fi
echo "Secret scan passed: no committed credentials detected."
