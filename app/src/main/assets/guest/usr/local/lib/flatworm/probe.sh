# Flatworm live agent probe. Sourced inside the rootfs by a login bash.
#
#   fw_probe <id> <binary> [fallback absolute paths...]
#
# Emits tab-separated lines consumed by AgentManager.parseProbeOutput():
#   FW_PROBE<TAB>id<TAB>OK|UNUSABLE|MISSING<TAB>path<TAB>detail
#
# "Installed" means the binary exists, is executable and actually answers
# `--version` in this rootfs. State files are never trusted.
fw_probe() {
    _id="$1"
    _bin="$2"
    shift 2

    # Claude Code's native installer may leave only versioned binaries behind.
    if [ "$_bin" = "claude" ] && [ ! -x "/root/.local/bin/claude" ] && [ -d "/root/.local/share/claude/versions" ]; then
        _latest="$(ls -1 /root/.local/share/claude/versions 2>/dev/null | sort -V 2>/dev/null | tail -n 1)"
        if [ -n "$_latest" ] && [ -x "/root/.local/share/claude/versions/$_latest" ]; then
            mkdir -p /root/.local/bin
            ln -sfn "/root/.local/share/claude/versions/$_latest" /root/.local/bin/claude 2>/dev/null || true
        fi
    fi

    _path=""
    _found="$(command -v "$_bin" 2>/dev/null || true)"
    if [ -n "$_found" ] && [ -f "$_found" ] && [ -x "$_found" ]; then
        _path="$_found"
    else
        for _c in "$@"; do
            if [ -f "$_c" ] && [ -x "$_c" ]; then
                _path="$_c"
                break
            fi
        done
    fi

    if [ -z "$_path" ]; then
        printf 'FW_PROBE\t%s\tMISSING\t\t\n' "$_id"
        return 0
    fi

    # </dev/null: never let an agent decide to open its TUI and wait for input.
    _out="$(timeout 25 "$_path" --version </dev/null 2>&1)"
    _rc=$?
    _first="$(printf '%s\n' "$_out" | sed -n '1{s/\r$//;p;}' | cut -c1-160 | tr '\t' ' ')"
    if [ "$_rc" -eq 0 ]; then
        # Optional version gate (e.g. OpenCode V2 nightly rejecting V1).
        if [ -n "${FW_VERSION_REGEX:-}" ] && ! printf '%s\n' "$_first" | grep -Eq "$FW_VERSION_REGEX"; then
            _hint="${FW_VERSION_HINT:-versión no admitida}"
            printf 'FW_PROBE\t%s\tUNUSABLE\t%s\t%s: %s\n' "$_id" "$_path" "$_hint" "$_first"
            return 0
        fi
        printf 'FW_PROBE\t%s\tOK\t%s\t%s\n' "$_id" "$_path" "$_first"
    else
        printf 'FW_PROBE\t%s\tUNUSABLE\t%s\trc=%s %s\n' "$_id" "$_path" "$_rc" "$_first"
    fi
    return 0
}
