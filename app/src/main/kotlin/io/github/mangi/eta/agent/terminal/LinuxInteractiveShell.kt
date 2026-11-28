package io.github.mangi.eta.agent.terminal

/** Interactive human console only. Agent command sessions retain their existing identity contract. */
internal object LinuxInteractiveShell {
    const val USER = "lemon"

    // Run inside the guest as root, never by writing a privileged rootfs from the App UID.
    val prepare: String = """
        set -e
        export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
        export HOME=/root
        umask 022
        if ! id -u lemon >/dev/null 2>&1; then
            if command -v useradd >/dev/null 2>&1; then
                useradd -m -s /bin/sh lemon
            elif command -v adduser >/dev/null 2>&1; then
                adduser -D -h /home/lemon -s /bin/sh lemon
            else
                echo 'ETA_LEMON_SETUP_FAILED: useradd/adduser is missing' >&2
                exit 126
            fi
        fi
        eta_uid=${'$'}(id -u lemon)
        eta_gid=${'$'}(id -g lemon)
        [ "${'$'}eta_uid" -ne 0 ] || { echo 'ETA_LEMON_SETUP_FAILED: lemon must not have UID 0' >&2; exit 126; }
        mkdir -p /home/lemon/.local/bin
        # Preserve existing user dotfiles; the terminal uses its own rc after loading them.
        cat > /home/lemon/.eta-console.rc <<'ETA_RC'
        [ -r /etc/profile ] && . /etc/profile
        if [ -n "${'$'}BASH_VERSION" ]; then
            [ -r "${'$'}HOME/.bashrc" ] && . "${'$'}HOME/.bashrc"
            PS1='\[\033[01;32m\]\u@eta\[\033[00m\]:\[\033[01;34m\]\w\[\033[00m\]\${'$'} '
        else
            [ -r "${'$'}HOME/.profile" ] && . "${'$'}HOME/.profile"
            PS1="${'$'}(printf '\033[01;32m')lemon@eta${'$'}(printf '\033[00m'):${'$'}(printf '\033[01;34m')\${'$'}{PWD}${'$'}(printf '\033[00m')\${'$'} "
        fi
        export PATH="${'$'}HOME/.local/bin:${'$'}PATH"
        export TERM=xterm-256color COLORTERM=truecolor
        export LS_COLORS='di=1;34:ln=1;36:so=1;35:pi=33:ex=1;32:bd=34;46:cd=34;43:su=30;41:sg=30;46:tw=30;42:ow=30;43'
        unset NO_COLOR
        alias ls='ls --color=auto'
        alias ll='ls -la --color=auto'
        alias l='ls -CF --color=auto'
        alias grep='grep --color=auto'
        ETA_RC
        chown "${'$'}eta_uid:${'$'}eta_gid" /home/lemon /home/lemon/.local /home/lemon/.local/bin /home/lemon/.eta-console.rc
        chmod 755 /home/lemon
        chmod 644 /home/lemon/.eta-console.rc
        # Both util-linux setpriv and su need Android network supplementary groups.
        if command -v groupadd >/dev/null 2>&1 && command -v usermod >/dev/null 2>&1; then
            groupadd -g 3003 -o eta_inet 2>/dev/null || true
            groupadd -g 3004 -o eta_net_raw 2>/dev/null || true
            usermod -aG eta_inet,eta_net_raw lemon 2>/dev/null || true
        elif command -v addgroup >/dev/null 2>&1; then
            addgroup -g 3003 eta_inet 2>/dev/null || true
            addgroup -g 3004 eta_net_raw 2>/dev/null || true
            addgroup lemon eta_inet 2>/dev/null || true
            addgroup lemon eta_net_raw 2>/dev/null || true
        fi
        if command -v sudo >/dev/null 2>&1; then
            mkdir -p /etc/sudoers.d
            printf 'lemon ALL=(ALL:ALL) NOPASSWD: ALL\n' > /etc/sudoers.d/eta-lemon
            chmod 440 /etc/sudoers.d/eta-lemon
        fi
    """.trimIndent()

    val login: String = """
        export HOME=/home/lemon USER=lemon LOGNAME=lemon
        export PATH=/home/lemon/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
        export TERM=xterm-256color COLORTERM=truecolor LANG=C.UTF-8 LC_ALL=C.UTF-8 TMPDIR=/tmp
        export ENV=/home/lemon/.eta-console.rc
        unset NO_COLOR
        cd /home/lemon || exit 126
        if [ -x /bin/bash ]; then
            export SHELL=/bin/bash
            exec /bin/bash --rcfile /home/lemon/.eta-console.rc -i
        fi
        export SHELL=/bin/sh
        exec /bin/sh -i
    """.trimIndent()

    fun chrootLaunch(): String = prepare + "\n" + """
        if [ -x /usr/bin/setpriv ]; then
            exec /usr/bin/setpriv --reuid "${'$'}eta_uid" --regid "${'$'}eta_gid" --groups "${'$'}eta_gid,3003,3004" \
                /bin/sh -c ${shellQuote(login)}
        fi
        if command -v su >/dev/null 2>&1; then
            exec su -s /bin/sh -c ${shellQuote(login)} lemon
        fi
        echo 'ETA_LEMON_LOGIN_FAILED: setpriv/su is missing' >&2
        exit 126
    """.trimIndent()
}
