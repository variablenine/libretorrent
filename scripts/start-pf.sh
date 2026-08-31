#!/data/data/com.termux/files/usr/bin/sh
#
# Proton VPN port forwarding loop for LibreTorrent (fork).
#
# Install:
#
#   mkdir -p ~/.termux/boot
#   cp scripts/start-pf.sh ~/.termux/boot/start-pf.sh
#   chmod +x ~/.termux/boot/start-pf.sh
#
# Then, once, put the key from LibreTorrent -> Settings -> Remote control into the key file
# (tap the key in that screen to copy it, then paste it in place of <key> below):
#
#   printf '%s' '<key>' > ~/.libretorrent-remote-key
#   chmod 600 ~/.libretorrent-remote-key
#
# and turn the "Enable remote control" switch on in that same settings screen.
# Nothing in this script needs editing.
#
# What it does, once every 45 seconds:
#   - renews the NAT-PMP lease on the WireGuard tunnel gateway
#   - pushes the assigned port to LibreTorrent whenever it changes
#   - pauses all torrents when the lease request fails, which is a reliable signal that the
#     tunnel is down, and resumes them when it comes back
#
# The pause is the leak protection: with no device wide kill switch, turning the VPN off stops
# torrent traffic within about ten seconds instead of leaving it seeding on the real IP.

# --- configuration -------------------------------------------------------------------------

# File holding the remote control key. Kept out of this script so the script needs no editing.
KEY_FILE="$HOME/.libretorrent-remote-key"

# Receiver component. The package is the fork's application ID, the class name comes from
# upstream's namespace, which is why the two halves don't match.
RECEIVER="org.proninyaroslav.libretorrent.fork/org.proninyaroslav.libretorrent.receiver.RemoteControlReceiver"

# WireGuard tunnel gateway that answers NAT-PMP
GATEWAY="10.2.0.1"

# Seconds between renewals. The lease is 60s, so this leaves headroom for one missed attempt.
INTERVAL=45

# Seconds to wait before retrying after a failure
RETRY_INTERVAL=10

# --- implementation ------------------------------------------------------------------------

ACTION_PREFIX="org.proninyaroslav.libretorrent.remote"

log() {
    echo "$(date +%m-%d_%H:%M) $*"
}

send_port() {
    am broadcast -n "$RECEIVER" \
        -a "$ACTION_PREFIX.ACTION_SET_PORT" \
        --es key "$REMOTE_KEY" \
        --ei port "$1" >/dev/null 2>&1
}

send_pause() {
    am broadcast -n "$RECEIVER" \
        -a "$ACTION_PREFIX.ACTION_PAUSE_ALL" \
        --es key "$REMOTE_KEY" >/dev/null 2>&1
}

send_resume() {
    am broadcast -n "$RECEIVER" \
        -a "$ACTION_PREFIX.ACTION_RESUME_ALL" \
        --es key "$REMOTE_KEY" >/dev/null 2>&1
}

if [ ! -r "$KEY_FILE" ]; then
    echo "$KEY_FILE is missing or unreadable."
    echo "Copy the key from LibreTorrent -> Settings -> Remote control, then run:"
    echo "  printf '%s' '<key>' > $KEY_FILE && chmod 600 $KEY_FILE"
    exit 1
fi

REMOTE_KEY=$(cat "$KEY_FILE")
if [ -z "$REMOTE_KEY" ]; then
    echo "$KEY_FILE is empty."
    exit 1
fi

termux-wake-lock

LAST_PORT=""
PAUSED=""

while true; do
    if natpmpc -a 1 0 udp 60 -g "$GATEWAY" >/dev/null 2>&1 &&
        natpmpc -a 1 0 tcp 60 -g "$GATEWAY" >"$TMPDIR/pfout" 2>&1; then

        PORT=$(grep -o 'public port [0-9]*' "$TMPDIR/pfout" | grep -o '[0-9]*')

        # Push the port before resuming, so nothing announces on a stale port first
        if [ -n "$PORT" ] && [ "$PORT" != "$LAST_PORT" ]; then
            send_port "$PORT"
            termux-notification -i pf --priority high \
                -t "Port changed: $PORT" -c "Pushed to LibreTorrent"
            LAST_PORT="$PORT"
            log "NEW $PORT"
        else
            log "OK $PORT"
        fi

        if [ "$PAUSED" = "1" ]; then
            send_resume
            PAUSED=""
            termux-notification -i pf --priority high \
                -t "Tunnel up" -c "Torrents resumed"
            log "RESUME"
        fi

        sleep "$INTERVAL"
    else
        # A natpmpc failure means the tunnel is down. Stop seeding on the real IP.
        if [ "$PAUSED" != "1" ]; then
            send_pause
            PAUSED=1
            termux-notification -i pf --priority high \
                -t "Tunnel down" -c "Torrents paused"
            log "FAIL, paused"
        else
            log "FAIL"
        fi

        # Force a re-push on recovery: reconnecting usually assigns a different port, and if it
        # doesn't, pushing the same port again is harmless.
        LAST_PORT=""

        sleep "$RETRY_INTERVAL"
    fi
done >>~/pf.log 2>&1
