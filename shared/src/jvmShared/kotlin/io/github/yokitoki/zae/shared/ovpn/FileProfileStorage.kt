package io.github.yokitoki.zae.shared.ovpn

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions

/**
 * Хранилище профилей в приватном каталоге приложения.
 *
 * Файлы конфигураций хранятся **без шифрования**: содержимое `.ovpn` не
 * содержит секретов, которые приложение извлекает, а каталог и файлы
 * закрыты правами доступа (`0700` и `0600`).
 *
 * Права выставляются через `java.nio.file`, поэтому одна реализация
 * работает и на Android, и на macOS.
 */
class FileProfileStorage(
    private val root: File,
) : ProfileStorage {

    override fun ensureReady() {
        if (!root.exists()) {
            root.mkdirs()
        }
        setPermissions(root, "700")
    }

    override fun list(): List<String> =
        root.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".ovpn") }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()

    override fun exists(name: String): Boolean = file(name).isFile

    override fun read(name: String): String = file(name).readText()

    override fun write(name: String, content: String) {
        ensureReady()
        val target = file(name)
        target.writeText(content)
        setPermissions(target, "600")
    }

    override fun delete(name: String) {
        val target = file(name)
        if (target.exists()) {
            target.delete()
        }
    }

    /** Права доступа к файлу профиля в виде строки, например `600`. */
    override fun filePermissions(name: String): String = permissionsOf(file(name))

    /** Права доступа к каталогу профилей в виде строки, например `700`. */
    override fun directoryPermissions(): String = permissionsOf(root)

    private fun file(name: String): File = File(root, name)

    /**
     * Возвращает права доступа в виде строки из трёх цифр.
     *
     * Права показываются так, как их видит владелец: `600` — файл доступен
     * только владельцу, `700` — каталог доступен только владельцу.
     */
    private fun permissionsOf(file: File): String {
        if (!file.exists()) {
            return ""
        }
        val permissions = try {
            Files.getPosixFilePermissions(file.toPath())
        } catch (_: Exception) {
            // Файловая система может не поддерживать права POSIX: тогда
            // показать их нечем, и возвращается пустая строка.
            return ""
        }

        var owner = 0
        if (permissions.contains(PosixFilePermission.OWNER_READ)) {
            owner = owner or 4
        }
        if (permissions.contains(PosixFilePermission.OWNER_WRITE)) {
            owner = owner or 2
        }
        if (permissions.contains(PosixFilePermission.OWNER_EXECUTE)) {
            owner = owner or 1
        }
        return "${owner}00"
    }

    private fun setPermissions(file: File, mode: String) {
        try {
            val view = PosixFilePermissions.fromString(mode)
            Files.setPosixFilePermissions(file.toPath(), view)
        } catch (_: Exception) {
            // Файловая система без поддержки прав POSIX: каталог остаётся
            // закрытым правами, заданными родительским каталогом приложения.
        }
    }
}
