package io.github.mangi.eta.agent.work

import io.github.mangi.eta.agent.terminal.files.FileToolBackend
import io.github.mangi.eta.agent.terminal.files.FileToolException
import io.github.mangi.eta.agent.terminal.files.FileToolKind

/** Rechecks canonical paths on every operation. Arbitrary Shell is separately denied by WorkSession. */
internal class ProjectFileBackend(private val delegate: FileToolBackend, root: String, protectedRoots: List<String> = emptyList()) : FileToolBackend by delegate {
    private val root = delegate.resolve(root)
    private val protected = protectedRoots.map(delegate::resolve)
    init { require(this.root.startsWith('/') && this.root != "/"); require(delegate.stat(this.root).kind == FileToolKind.DIRECTORY) { "请绑定已存在的项目目录" } }
    private fun checked(path: String): String {
        val resolved = delegate.resolve(path)
        if (protected.any { ProjectInstructions.within(it, resolved) }) throw FileToolException("PROJECT_CONTROL_DATA_DENIED", "项目工具不得读写应用的权限、凭据或任务控制数据")
        if (resolved.split('/').any { it == ".." || it == "." } || !ProjectInstructions.within(root, resolved)) throw FileToolException("PROJECT_SCOPE_DENIED", "路径超出当前项目：$resolved")
        return resolved
    }
    override fun resolve(path: String): String = checked(path)
    override fun stat(path: String) = delegate.stat(checked(path))
    override fun readBytes(path: String, offset: Long, limit: Int) = delegate.readBytes(checked(path), offset, limit)
    override fun list(path: String, offset: Int, limit: Int, expectedRevision: String?) = delegate.list(checked(path), offset, limit, expectedRevision)
    override fun write(path: String, bytes: ByteArray, append: Boolean, expectedRevision: String?, expectedSha256: String?) =
        delegate.write(checked(path), bytes, append, expectedRevision, expectedSha256)
    override fun delete(path: String, expectedRevision: String, expectedSha256: String) = delegate.delete(checked(path), expectedRevision, expectedSha256)
}
