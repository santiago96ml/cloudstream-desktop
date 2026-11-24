package com.lagradost.desktop.runtime

import android.util.Log
import com.googlecode.d2j.Method
import com.googlecode.d2j.dex.Dex2Asm
import com.googlecode.d2j.dex.DexExceptionHandler
import com.googlecode.d2j.dex.ExDex2Asm
import com.googlecode.d2j.dex.LambadaNameSafeClassAdapter
import com.googlecode.d2j.node.DexFileNode
import com.googlecode.d2j.node.DexMethodNode
import com.googlecode.d2j.reader.DexFileReader
import com.googlecode.d2j.reader.MultiDexFileReader
import com.lagradost.desktop.storage.DesktopPaths
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.MethodTooLargeException
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.MethodNode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class DexConversionResult(
    val jarFile: File,
    val classCount: Int,
    val failedMethods: List<String>,
    val errors: List<String>,
    val durationMs: Long,
    val fromCache: Boolean,
)

/**
 * Converts CloudStream `.cs3` archives (Android Dalvik `.dex` bytecode + manifest/resources)
 * into standard JVM `.jar` files cached by SHA-256 on desktop.
 */
object DexToJarConverter {
    private const val TAG = "DexToJarConverter"
    private const val CONVERTER_VERSION = 1

    fun convertOrCached(cs3File: File): DexConversionResult {
        require(cs3File.isFile) { "Plugin file does not exist: ${cs3File.absolutePath}" }
        val bytes = cs3File.readBytes()
        val sha256 = sha256Hex(bytes)
        val outJar = File(DesktopPaths.dexCacheDir, "${sha256}_v${CONVERTER_VERSION}.jar")
        if (outJar.isFile && outJar.length() > 0L) {
            return DexConversionResult(
                jarFile = outJar,
                classCount = -1,
                failedMethods = emptyList(),
                errors = emptyList(),
                durationMs = 0L,
                fromCache = true,
            )
        }
        return convertBytesToJar(bytes, outJar)
    }

    fun convertBytesToJar(cs3OrDexBytes: ByteArray, outJar: File): DexConversionResult {
        val start = System.currentTimeMillis()
        val failedMethods = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val classes = LinkedHashMap<String, ByteArray>()
        val nonDexEntries = extractNonDexEntries(cs3OrDexBytes)

        val reader = MultiDexFileReader.open(cs3OrDexBytes)
        val fileNode = DexFileNode()
        // Keep Kotlin mangled names verbatim (e.g. Result.constructor-impl contains '-')
        reader.accept(
            fileNode,
            DexFileReader.SKIP_DEBUG or DexFileReader.IGNORE_READ_EXCEPTION or DexFileReader.DONT_SANITIZE_NAMES
        )

        val cvf = com.googlecode.d2j.dex.ClassVisitorFactory { _ ->
            val cw = ClassWriter(ClassWriter.COMPUTE_MAXS)
            val rca = LambadaNameSafeClassAdapter(cw, true)
            object : ClassVisitor(Opcodes.ASM9, rca) {
                override fun visitEnd() {
                    super.visitEnd()
                    val className = rca.getClassName()
                    try {
                        classes[className] = cw.toByteArray()
                    } catch (mtle: MethodTooLargeException) {
                        errors += "MethodTooLarge in $className (${mtle.methodName}): retrying stubbed"
                        Log.w(TAG, "MethodTooLargeException in $className.${mtle.methodName}, stubbing oversized method")
                        // Fallback handled per-method below; keep best effort
                    } catch (t: Throwable) {
                        errors += "ClassWrite $className: ${t.message}"
                        Log.w(TAG, "Failed writing class $className: ${t.message}")
                    }
                }
            }
        }

        val handler = object : DexExceptionHandler {
            override fun handleFileException(e: Exception) {
                errors += "file: ${e.message}"
                Log.w(TAG, "Dex file exception: ${e.message}")
            }

            override fun handleMethodTranslateException(
                method: Method,
                methodNode: DexMethodNode,
                mv: MethodVisitor,
                e: Exception
            ) {
                val where = "${method.owner}->${method.name}${method.desc}"
                failedMethods += "$where: ${e.message}"
                val msg = ("Desktop DEX translation failed at $where: ${e.message}").take(4000)
                mv.visitTypeInsn(Opcodes.NEW, "java/lang/RuntimeException")
                mv.visitInsn(Opcodes.DUP)
                mv.visitLdcInsn(msg)
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/RuntimeException", "<init>", "(Ljava/lang/String;)V", false)
                mv.visitInsn(Opcodes.ATHROW)
            }
        }

        object : ExDex2Asm(handler) {
            override fun convertCode(methodNode: DexMethodNode, mv: MethodVisitor, clzCtx: Dex2Asm.ClzCtx) {
                val probeNode = MethodNode(
                    Opcodes.ASM9,
                    methodNode.access,
                    methodNode.method.name,
                    methodNode.method.desc,
                    null,
                    null
                )
                try {
                    val ir = dex2ir(methodNode)
                    optimize(ir)
                    ir2j(ir, probeNode, clzCtx)
                    // Verify method size fits JVM 64KB limit before writing into real ClassWriter
                    val probeCw = ClassWriter(ClassWriter.COMPUTE_MAXS)
                    probeCw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "probe/SizeCheck", null, "java/lang/Object", null)
                    probeNode.accept(probeCw)
                    probeCw.visitEnd()
                    probeCw.toByteArray()
                    probeNode.instructions.resetLabels()
                    probeNode.accept(mv)
                } catch (e: Exception) {
                    val fallback = MethodNode(
                        Opcodes.ASM9,
                        methodNode.access,
                        methodNode.method.name,
                        methodNode.method.desc,
                        null,
                        null
                    )
                    handler.handleMethodTranslateException(methodNode.method, methodNode, fallback, e)
                    fallback.accept(mv)
                }
            }
        }.convertDex(fileNode, cvf)

        outJar.parentFile?.mkdirs()
        val tmp = File(outJar.parentFile, "${outJar.name}.tmp")
        ZipOutputStream(FileOutputStream(tmp)).use { zos ->
            for ((entryName, entryBytes) in nonDexEntries) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(entryBytes)
                zos.closeEntry()
            }
            for ((className, classBytes) in classes) {
                zos.putNextEntry(ZipEntry("$className.class"))
                zos.write(classBytes)
                zos.closeEntry()
            }
        }
        try {
            Files.move(tmp.toPath(), outJar.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), outJar.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }

        val elapsed = System.currentTimeMillis() - start
        Log.i(TAG, "Converted ${classes.size} classes -> ${outJar.name} in ${elapsed}ms (failedMethods=${failedMethods.size})")
        return DexConversionResult(
            jarFile = outJar,
            classCount = classes.size,
            failedMethods = failedMethods,
            errors = errors,
            durationMs = elapsed,
            fromCache = false,
        )
    }

    private fun extractNonDexEntries(zipBytes: ByteArray): Map<String, ByteArray> {
        // Check ZIP PK magic header
        if (zipBytes.size < 4 || zipBytes[0] != 0x50.toByte() || zipBytes[1] != 0x4B.toByte()) {
            return emptyMap()
        }
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (!entry.isDirectory &&
                    !(name.startsWith("classes") && name.endsWith(".dex")) &&
                    !name.endsWith(".class")
                ) {
                    val out = ByteArrayOutputStream()
                    zis.copyTo(out)
                    entries[name] = out.toByteArray()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return entries
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
