package com.autojs6.studio.model

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Crash-safe file writes shared by the desktop and Android storages.
 *
 * `File.writeText` truncates first and then writes, so a crash, power cut or full disk in
 * between leaves a half-written JSON that the next launch cannot read. Here the new content
 * goes to a temp file in the same directory, is fsync'ed, and then replaces the target with an
 * atomic rename. The previous good version is kept as `<name>.bak`.
 */
object AtomicFiles {

    /**
     * @param keepBackup 为 false 时不生成 `<name>.bak`。凭据文件要用它：`.bak` 不在备份排除规则的
     *   精确文件名里，而且「关闭记住令牌」写入 `{}` 时，旧令牌恰好会被备份进去。
     */
    fun write(target: File, text: String, keepBackup: Boolean = true) {
        val dir = target.absoluteFile.parentFile ?: throw IOException("没有父目录：$target")
        if (!dir.exists() && !dir.mkdirs() && !dir.exists()) throw IOException("无法创建目录：$dir")
        // 临时文件名必须唯一。固定成 `${target.name}.tmp` 时，两个写入者（防抖保存与手动
        // Ctrl+S、或两个进程）会交错写同一个 tmp 再各自 rename，落盘结果就是两段 JSON 拼在
        // 一起的坏文件，而 save() 还当成功——这比直接报错难查得多。
        val tmp = File(dir, "${target.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (keepBackup && target.exists()) backupBestEffort(target, dir)
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            // 失败路径也要收干净：残留的 tmp 既占磁盘，也会让"上次写入被打断"这类判断误判。
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }

    /**
     * 把当前 [target] 存成 `<name>.bak`。
     *
     * 直接 `Files.copy(..., REPLACE_EXISTING)` 会先截断旧备份再拷内容，中途崩溃/断电就把
     * **唯一**的备份变成半截文件（而且 runCatching 正好把这个失败吞掉）。改成先拷到
     * `*.bak.tmp`，再原子改名覆盖。
     *
     * 整体仍是 best effort：备份失败不能拦住用户保存最新内容。
     */
    private fun backupBestEffort(target: File, dir: File) {
        runCatching {
            val bak = File(dir, "${target.name}.bak")
            val bakTmp = File(dir, "${target.name}.${System.nanoTime()}.bak.tmp")
            try {
                Files.copy(target.toPath(), bakTmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
                try {
                    Files.move(bakTmp.toPath(), bak.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (e: AtomicMoveNotSupportedException) {
                    Files.move(bakTmp.toPath(), bak.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                if (bakTmp.exists()) runCatching { bakTmp.delete() }
            }
        }
    }

    /**
     * Reads [target]; null only when the file does not exist. Any read error is thrown, so the
     * caller can tell "first run" from "the user's file is there but unreadable".
     */
    fun readOrNull(target: File): String? {
        if (!target.exists()) {
            val dir = target.absoluteFile.parentFile ?: return null
            // 只有"上一次写入被打断"的证据才回退 .bak：本模块的备份发生在 rename 之前、rename
            // 本身是原子的，正常路径**不可能**只留下 .bak。真正会出现的场景是写到一半进程被杀，
            // 同目录留着 `project.json.<nanoTime>.tmp`。没有这个证据就说明目标是被外部删掉的，
            // 此时把 .bak 当当前项目读回来，等于把用户的删除操作静默撤销。
            val interrupted = dir.listFiles()?.any { f ->
                f.isFile && f.name.startsWith(target.name + ".") && f.name.endsWith(".tmp")
            } == true
            if (!interrupted) return null
            val bak = File(dir, "${target.name}.bak")
            return if (bak.exists()) bak.readText(Charsets.UTF_8) else null
        }
        return target.readText(Charsets.UTF_8)
    }

    fun backupBroken(target: File, raw: String): String {
        val copy = File(target.absoluteFile.parentFile, "project.corrupt-${System.currentTimeMillis()}.json")
        write(copy, raw)
        return copy.absolutePath
    }
}
