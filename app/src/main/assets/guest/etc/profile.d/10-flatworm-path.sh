# Managed by Flatworm. Keeps every agent bin dir on PATH for login shells
# (bash -l rebuilds PATH from /etc/profile and would otherwise drop them).
# npm global installs go to /usr/local so their binaries land on PATH too.
export NPM_CONFIG_PREFIX="${NPM_CONFIG_PREFIX:-/usr/local}"

for _fw_dir in \
    /root/.opencode/bin \
    /root/.grok/bin \
    /root/.local/bin \
    /usr/local/bin
do
    case ":$PATH:" in
        *":$_fw_dir:"*) ;;
        *) PATH="$_fw_dir:$PATH" ;;
    esac
done
export PATH
unset _fw_dir
