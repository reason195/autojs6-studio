package com.autojs6.studio.platform

/** 读凭据文件的结果。「没有」和「读不出来」必须分开：后者一旦当成前者，下次保存就会覆盖掉原来的密文。 */
sealed interface SecretRead {
    data object Missing : SecretRead
    data class Ok(val text: String) : SecretRead
    /** 文件还在，但解不开（系统密钥丢失、密钥库暂时出错或文件损坏）。 */
    data object Unreadable : SecretRead
}

enum class SecretWrite {
    SAVED,
    /** 系统加密不可用，已按明文存进应用私有目录；界面必须告诉用户。 */
    SAVED_PLAINTEXT,
    /** 没有写入，磁盘上的原内容不变。 */
    FAILED
}

/** 存 MCP 令牌与模型 API Key 的文件。 */
interface SecretStore {
    fun read(path: String): SecretRead
    fun write(path: String, content: String): SecretWrite
}

/** 没有专用凭据存储的平台（测试、预览）按普通文件处理。 */
internal fun Platform.readSecret(path: String): SecretRead =
    secretStore?.read(path) ?: readTextFile(path)?.let { SecretRead.Ok(it) } ?: SecretRead.Missing

internal fun Platform.writeSecret(path: String, content: String): SecretWrite =
    secretStore?.write(path, content)
        ?: if (writeTextFile(path, content)) SecretWrite.SAVED else SecretWrite.FAILED
