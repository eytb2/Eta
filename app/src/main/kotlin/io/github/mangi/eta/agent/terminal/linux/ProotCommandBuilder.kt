package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.agent.terminal.linux.SharedFolderMount
import io.github.mangi.eta.agent.terminal.linux.SharedFolderMounts
import io.github.mangi.eta.agent.terminal.LinuxInteractiveShell
import java.io.File
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.shellQuote

/** guest 的 root 只是 UID 映射，宿主进程始终保留 App UID。 */
internal object ProotCommandBuilder {
    fun available(): Boolean = TerminalRuntime.nativeExecutable("libproot_exec.so") != null &&
        TerminalRuntime.nativeExecutable("libproot_loader.so") != null

    fun payload(
        rootfsPath: String,
        command: String?,
        sharedMounts: List<SharedFolderMount> = emptyList(),
        termType: String = "dumb",
        nativeDirectory: File? = TerminalRuntime.nativeLibraryDir,
        workspace: String = TerminalRuntime.userWorkspacePath,
        tempDirectory: File = TerminalRuntime.temporaryDirectory,
        publicStorageGranted: Boolean = TerminalRuntime.publicStorageGranted,
        interactiveUser: String? = null,
    ): String {
        require(interactiveUser == null || (command == null && interactiveUser == LinuxInteractiveShell.USER))
        val native = nativeDirectory ?: return "echo ETA_PROOT_UNAVAILABLE >&2; exit 127"
        val proot = File(native, "libproot_exec.so").absolutePath
        val loader = File(native, "libproot_loader.so").absolutePath
        val args = mutableListOf(proot, "--root-id", "--link2symlink", "--kill-on-exit", "--sysvipc", "-r", rootfsPath, "-w", "/workspace")
        fun bind(source: String, destination: String = source) {
            require(':' !in source && ':' !in destination) { "共享路径不能包含冒号" }
            args += listOf("-b", "$source:$destination")
        }
        listOf("/dev", "/proc", "/sys").filter { File(it).isDirectory }.forEach { bind(it) }
        bind(workspace, "/workspace")
        bind(tempDirectory.absolutePath, "/dev/shm")
        if (publicStorageGranted && File("/storage/emulated/0").canRead()) bind("/storage/emulated/0")
        sharedMounts.filter {
            SharedFolderMounts.validateName(it.name, emptyList()) == null &&
                permittedSharedSource(it.sourcePath, publicStorageGranted) &&
                File(it.sourcePath).isDirectory && File(it.sourcePath).canRead()
        }.forEach {
            bind(it.sourcePath, "${SharedFolderMounts.LINUX_MOUNTS_ROOT}/${it.name}")
        }
        if (interactiveUser == LinuxInteractiveShell.USER) {
            // Bootstrap as guest root, then use PRoot's UID mapping for the human shell.
            // su/setpriv under --root-id would continue to report root on some PRoot builds.
            val guestEnv = listOf("/usr/bin/env", "-i", "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "HOME=/root", "TERM=$termType")
            val bootstrap = args + guestEnv + listOf("/bin/sh", "-c", LinuxInteractiveShell.prepare + "\nprintf '%s:%s' \"${'$'}eta_uid\" \"${'$'}eta_gid\"")
            val userArgs = args.filterNot { it == "--root-id" }.toMutableList()
            userArgs[userArgs.indexOf("-w") + 1] = "/home/lemon"
            val userCommand = userArgs.joinToString(" ", transform = ::shellQuote) +
                " --change-id=\"${'$'}eta_identity\" " +
                (guestEnv + listOf("/bin/sh", "-c", LinuxInteractiveShell.login)).joinToString(" ", transform = ::shellQuote)
            return "[ -x ${shellQuote(proot)} ] && [ -x ${shellQuote(loader)} ] || { echo ETA_PROOT_UNAVAILABLE >&2; exit 127; }; " +
                "mkdir -p ${shellQuote(workspace)} ${shellQuote(tempDirectory.absolutePath)} || exit 125; " +
                "export PROOT_LOADER=${shellQuote(loader)} PROOT_TMP_DIR=${shellQuote(tempDirectory.absolutePath)}; unset LD_PRELOAD; " +
                "eta_identity=${'$'}(" + bootstrap.joinToString(" ", transform = ::shellQuote) + ") || exit 126; " +
                "case \"${'$'}eta_identity\" in *[!0-9:]*|0:*|:*) echo ETA_LEMON_SETUP_FAILED >&2; exit 126;; esac; " +
                "exec $userCommand"
        }
        val hasBash = File(rootfsPath, "bin/bash").exists()
        val shell = if (command == null && hasBash) "/bin/bash" else "/bin/sh"
        args += listOf(
            "/usr/bin/env", "-i",
            "HOME=/root", "USER=root", "LOGNAME=root", "SHELL=$shell", "TERM=$termType",
            "COLORTERM=truecolor",
            "LS_COLORS=di=1;34:ln=1;36:so=1;35:pi=33:ex=1;32:bd=34;46:cd=34;43:su=30;41:sg=30;46:tw=30;42:ow=30;43",
            "LANG=C.UTF-8", "LC_ALL=C.UTF-8", "TMPDIR=/tmp", "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        )
        if (command != null) {
            args += "NO_COLOR=1"
            args += listOf(shell, "-lc", command)
        } else {
            args += listOf(shell, "-l")
        }
        return "[ -x ${shellQuote(proot)} ] && [ -x ${shellQuote(loader)} ] || { echo ETA_PROOT_UNAVAILABLE >&2; exit 127; }; " +
            "mkdir -p ${shellQuote(workspace)} ${shellQuote(tempDirectory.absolutePath)} || exit 125; " +
            "export PROOT_LOADER=${shellQuote(loader)} PROOT_TMP_DIR=${shellQuote(tempDirectory.absolutePath)}; " +
            "unset LD_PRELOAD; " + args.joinToString(" ", transform = ::shellQuote)
    }
    internal fun permittedSharedSource(path: String, publicStorageGranted: Boolean): Boolean {
        val canonical = File(path).canonicalPath
        val publicPath = canonical == "/sdcard" || canonical.startsWith("/sdcard/") ||
            canonical == "/storage" || canonical.startsWith("/storage/") ||
            canonical == "/mnt/media_rw" || canonical.startsWith("/mnt/media_rw/") ||
            canonical.startsWith("/mnt/runtime/") || canonical.startsWith("/mnt/user/")
        return !publicPath || publicStorageGranted
    }

}
