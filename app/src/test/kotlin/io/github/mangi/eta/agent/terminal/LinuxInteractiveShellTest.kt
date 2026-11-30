package io.github.mangi.eta.agent.terminal

import io.github.mangi.eta.agent.terminal.linux.ProotCommandBuilder

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LinuxInteractiveShellTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun guestScriptsAndNestedLaunchPayloadsHaveValidShellSyntax() {
        val scripts = listOf(
            LinuxInteractiveShell.prepare, LinuxInteractiveShell.login, LinuxInteractiveShell.chrootLaunch(),
            ShellProcessSupervisor().buildLinuxPayload("/rootfs 'quoted", null, interactiveUser = "lemon"),
        )
        scripts.forEach { script ->
            val process = ProcessBuilder("sh", "-n").redirectErrorStream(true).start()
            process.outputStream.bufferedWriter().use { it.write(script) }
            val diagnostic = process.inputStream.bufferedReader().readText()
            assertEquals(diagnostic, 0, process.waitFor())
        }
    }

    @Test fun prootBootstrapsAsRootThenMapsTheActualLemonUidAndGid() {
        val native = temporary.newFolder("native 'quote")
        File(native, "libproot_exec.so").apply {
            // Emulate the bootstrap output. The second invocation records the real argv.
            writeText("#!/bin/sh\ncase \" \$* \" in *' --root-id '*) printf 1234:2345;; *) printf '%s\\n' \"\$@\";; esac\n")
            setExecutable(true)
        }
        File(native, "libproot_loader.so").apply { writeText("loader"); setExecutable(true) }
        val script = ProotCommandBuilder.payload(
            rootfsPath = "/rootfs 'quoted", command = null, interactiveUser = "lemon",
            nativeDirectory = native, workspace = temporary.newFolder("workspace").path,
            tempDirectory = temporary.newFolder("tmp"),
        )
        val process = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start()
        val args = process.inputStream.bufferedReader().readLines()
        assertEquals(args.joinToString("\n"), 0, process.waitFor())
        assertTrue(args.contains("--change-id=1234:2345"))
        assertFalse(args.contains("--root-id"))
        assertTrue(args.contains("/home/lemon"))
        assertTrue(args.joinToString("\n").contains("--rcfile /home/lemon/.eta-console.rc -i"))
    }

    @Test fun failedBootstrapDoesNotFallBackToRoot() {
        val native = temporary.newFolder("failed-native")
        File(native, "libproot_exec.so").apply { writeText("#!/bin/sh\nexit 19\n"); setExecutable(true) }
        File(native, "libproot_loader.so").apply { writeText("loader"); setExecutable(true) }
        val script = ProotCommandBuilder.payload(
            "/rootfs", null, interactiveUser = "lemon", nativeDirectory = native,
            workspace = temporary.newFolder("workspace2").path, tempDirectory = temporary.newFolder("tmp2"),
        )
        assertEquals(126, ProcessBuilder("sh", "-c", script).start().waitFor())
    }

    @Test fun agentCommandPayloadRetainsItsExistingRootContract() {
        val script = ShellProcessSupervisor().buildLinuxPayload("/rootfs", "id")
        assertTrue(script.contains("HOME=/root USER=root"))
        assertTrue(script.contains("NO_COLOR=1"))
        assertFalse(script.contains("ETA_LEMON_SETUP_FAILED"))
    }
}
