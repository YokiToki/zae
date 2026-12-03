package io.github.yokitoki.zae.shared.ovpn

import java.io.File
import java.io.IOException

/**
 * Результат чтения файла конфигурации с диска.
 */
sealed interface OvpnFileReadResult {

    /** Файл прочитан. */
    data class Success(val content: String) : OvpnFileReadResult

    /** Файл прочитать не удалось. */
    data class Failure(val reason: OvpnFileReadFailure) : OvpnFileReadResult
}

/**
 * Причина отказа при чтении файла конфигурации.
 */
enum class OvpnFileReadFailure {
    /** Файл не найден. */
    NOT_FOUND,

    /** По указанному пути находится каталог, а не файл. */
    NOT_A_FILE,

    /** Расширение файла не `.ovpn`. */
    NOT_A_PROFILE_EXTENSION,

    /** Размер файла превышает предел конфигурации. */
    TOO_LARGE,

    /** Файл не удалось прочитать. */
    UNREADABLE,
}

/**
 * Чтение файла конфигурации `.ovpn` с диска.
 *
 * Функция не зависит от AWT: ею пользуются и настольная версия, и
 * любой другой JVM-код, а проверка не требует окна.
 *
 * Предел размера проверяется дважды: до чтения — по атрибуту файла,
 * чтобы файл неограниченного размера не попал в память, и после
 * чтения — по фактической длине, чтобы файл, выросший между проверкой
 * и чтением, тоже был отклонён.
 */
object OvpnFileReader {

    /**
     * Расширение файла конфигурации.
     */
    const val PROFILE_EXTENSION: String = ".ovpn"

    /**
     * Читает файл конфигурации.
     *
     * @param file файл конфигурации.
     * @return содержимое файла или причина отказа.
     */
    fun read(file: File): OvpnFileReadResult {
        if (!file.exists()) {
            return OvpnFileReadResult.Failure(OvpnFileReadFailure.NOT_FOUND)
        }
        if (file.isDirectory) {
            return OvpnFileReadResult.Failure(OvpnFileReadFailure.NOT_A_FILE)
        }
        if (!file.name.endsWith(PROFILE_EXTENSION, ignoreCase = true)) {
            return OvpnFileReadResult.Failure(OvpnFileReadFailure.NOT_A_PROFILE_EXTENSION)
        }
        if (file.length() > OvpnDirectiveAllowlist.MAX_FILE_SIZE_BYTES) {
            return OvpnFileReadResult.Failure(OvpnFileReadFailure.TOO_LARGE)
        }

        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return OvpnFileReadResult.Failure(OvpnFileReadFailure.UNREADABLE)
        }

        if (bytes.size > OvpnDirectiveAllowlist.MAX_FILE_SIZE_BYTES) {
            return OvpnFileReadResult.Failure(OvpnFileReadFailure.TOO_LARGE)
        }

        return OvpnFileReadResult.Success(bytes.toString(Charsets.UTF_8))
    }

    /**
     * Имя профиля, предложенное по имени файла.
     *
     * Имя файла — только подсказка: если в самой конфигурации есть
     * директива `name`, она имеет приоритет.
     *
     * @param file файл конфигурации.
     * @return имя файла без расширения.
     */
    fun suggestedName(file: File): String = file.name.removeSuffix(PROFILE_EXTENSION)
}
