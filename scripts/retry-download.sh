#!/usr/bin/env bash
# Run an idempotent dependency command. Keep the command's exit status and diagnostics.
set -eu

log=$(mktemp)
trap 'rm -f "$log"' EXIT
retries=3
if [[ ${1##*/} == sdkmanager ]]; then retries=1; fi
delay=2
http_status='429 Too Many Requests|50[0234] (Internal Server Error|Bad Gateway|Service Unavailable|Gateway Timeout)'
transport='i/o timeout|TLS handshake timeout|connection reset by peer|temporary failure in name resolution|unexpected EOF|stream error:.*INTERNAL_ERROR'
sdk_error='java\.net\.(SocketTimeoutException|SocketException: Connection reset)|HTTP response code: (429|50[0234]) for URL: https?://'

for ((attempt=0; ; attempt++)); do
    set +e
    "$@" 2>&1 | tee "$log"
    status=("${PIPESTATUS[@]}")
    set -e
    if ((status[1] != 0)); then exit "${status[1]}"; fi
    if ((status[0] == 0 || status[0] >= 128 || attempt >= retries)); then exit "${status[0]}"; fi

    # Go includes the dependency URL on its error line. sdkmanager also reports
    # transport exceptions from Java, sometimes without repeating the URL.
    if grep -Eiq 'checksum mismatch|SECURITY ERROR|certificate verify failed|certificate signed by unknown authority' "$log"; then
        exit "${status[0]}"
    fi
    if [[ ${1##*/} == gradlew ]]; then
        # Inspect Gradle's failure summaries only. Test output can also mention HTTP 429.
        if ! awk '
            /^\* What went wrong:/ { sections++; summary = 1; resolution = 0; next }
            /^\*/ { summary = 0 }
            summary && /Could not (resolve|download)/ { resolution = 1 }
            summary && resolution && /> Could not (GET|HEAD) .https?:\/\/.*Received status code [0-9]+ from server:/ {
                if ($0 !~ /Received status code 429 from server:/) permanent = 1
                if (last != sections) { retryable++; last = sections }
            }
            END { exit !(sections && retryable == sections && !permanent) }
        ' "$log"; then exit "${status[0]}"; fi
    elif ! grep -Eiq "https?://.*($http_status|$transport)|$sdk_error" "$log"; then
        exit "${status[0]}"
    fi
    echo "Dependency download failed temporarily; retrying in ${delay}s." >&2
    sleep "$delay"
    delay=$((delay * 2))
done
