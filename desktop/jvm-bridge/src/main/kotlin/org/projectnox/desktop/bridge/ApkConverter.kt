package org.projectnox.desktop.bridge

import com.google.gson.GsonBuilder
import com.googlecode.d2j.dex.Dex2jar
import com.googlecode.d2j.dex.DexExceptionHandler
import com.googlecode.d2j.node.DexMethodNode
import com.googlecode.d2j.reader.MultiDexFileReader
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.AbstractInsnNode
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.InsnNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.TypeInsnNode
import org.objectweb.asm.tree.VarInsnNode
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class ConvertedExtensionMeta(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val appLabel: String,
    val extensionClass: String,
    val nsfw: Int,
    val contentWarning: Int,
    val extensionLib: String,
    val apkSha256: String,
    val jarSha256: String,
    val dexCount: Int,
    val hasNativeLibs: Boolean,
    val nativeLibs: List<String>,
)

object ApkConverter {
    private const val MAX_APK_BYTES = 100L * 1024L * 1024L
    private const val MAX_ENTRY_BYTES = 64L * 1024L * 1024L
    private const val MAX_ENTRIES = 10_000
    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun convert(apkFile: File, outJar: File, outMeta: File): ConvertedExtensionMeta {
        require(apkFile.isFile) { "APK not found: ${apkFile.name}" }
        require(apkFile.length() in 1..MAX_APK_BYTES) { "APK size out of bounds: ${apkFile.length()}" }

        val apkSha = sha256(apkFile)
        val tmpDir = Files.createTempDirectory("nox-d2j-").toFile()
        try {
            var manifestMeta = AxmlMetadata()
            val dexFiles = mutableListOf<Pair<String, ByteArray>>()
            val assetEntries = mutableListOf<Pair<String, ByteArray>>()
            val nativeLibs = mutableListOf<String>()

            ZipFile(apkFile).use { zip ->
                var count = 0
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    count++
                    require(count <= MAX_ENTRIES) { "APK exceeds max entry count" }
                    val name = entry.name
                    // ZIP Slip guard
                    require(!name.startsWith("/") && !name.contains("..")) {
                        "Unsafe ZIP entry path: $name"
                    }
                    if (entry.isDirectory) continue

                    if (name.startsWith("lib/") && name.endsWith(".so")) {
                        nativeLibs.add(name)
                        continue
                    }

                    if (name == "AndroidManifest.xml") {
                        val bytes = readBounded(zip, entry)
                        manifestMeta = AxmlParser.parse(bytes)
                    } else if (name.matches(Regex("^classes\\d*\\.dex$"))) {
                        dexFiles.add(name to readBounded(zip, entry))
                    } else if (name.startsWith("assets/")) {
                        assetEntries.add(name to readBounded(zip, entry))
                    }
                }
            }

            require(dexFiles.isNotEmpty()) { "APK contains no classes*.dex" }
            require(manifestMeta.packageName.isNotBlank()) { "APK manifest missing package name" }
            require(manifestMeta.extensionClass.isNotBlank()) { "APK manifest missing tachiyomi.extension.class" }

            // Convert each DEX to an intermediate JAR via DexPatcher/dex2jar
            val partJars = mutableListOf<File>()
            dexFiles.sortBy { it.first }
            for ((idx, pair) in dexFiles.withIndex()) {
                val (dexName, dexBytes) = pair
                val partJar = File(tmpDir, "part_$idx.jar")
                val reader = MultiDexFileReader.open(dexBytes)
                val handler = object : DexExceptionHandler {
                    override fun handleFileException(e: Exception) {
                        System.err.println("[D2J-FILE-ERR] ${e.message}")
                    }
                    override fun handleMethodTranslateException(
                        method: com.googlecode.d2j.Method,
                        methodNode: DexMethodNode,
                        mv: MethodVisitor,
                        e: Exception,
                    ) {
                        System.err.println("[D2J-METHOD-ERR] $method: ${e.message}")
                    }
                }
                Dex2jar.from(reader)
                    .withExceptionHandler(handler)
                    .reUseReg(false)
                    .topoLogicalSort()
                    .skipDebug(true)
                    .optimizeSynchronized(false)
                    .printIR(false)
                    .noCode(false)
                    .skipExceptions(false)
                    .dontSanitizeNames(true)
                    .computeFrames(true)
                    .to(partJar.toPath())
                partJars.add(partJar)
                System.err.println("[CONVERT] Converted $dexName -> ${partJar.length()} bytes")
            }

            outJar.parentFile?.mkdirs()
            val classBytesByEntry = LinkedHashMap<String, ByteArray>()
            val otherEntries = LinkedHashMap<String, ByteArray>()
            val seen = HashSet<String>()
            for (part in partJars) {
                ZipFile(part).use { pzip ->
                    val pe = pzip.entries()
                    while (pe.hasMoreElements()) {
                        val e = pe.nextElement()
                        if (e.isDirectory || !seen.add(e.name)) continue
                        val bytes = pzip.getInputStream(e).use { it.readBytes() }
                        if (e.name.endsWith(".class")) {
                            classBytesByEntry[e.name] = bytes
                        } else {
                            otherEntries[e.name] = bytes
                        }
                    }
                }
            }
            val repairedClasses = repairR8InlinedObjectConstructors(classBytesByEntry)
            val finalClasses = recomputeFramesWithDexHierarchy(repairedClasses)
            ZipOutputStream(FileOutputStream(outJar)).use { zos ->
                for ((name, bytes) in finalClasses) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(bytes)
                    zos.closeEntry()
                }
                for ((name, bytes) in otherEntries) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(bytes)
                    zos.closeEntry()
                }
                for ((assetName, assetBytes) in assetEntries) {
                    if (seen.add(assetName)) {
                        zos.putNextEntry(ZipEntry(assetName))
                        zos.write(assetBytes)
                        zos.closeEntry()
                    }
                }
            }

            val jarSha = sha256(outJar)
            val meta = ConvertedExtensionMeta(
                packageName = manifestMeta.packageName,
                versionCode = manifestMeta.versionCode,
                versionName = manifestMeta.versionName,
                appLabel = manifestMeta.appLabel,
                extensionClass = manifestMeta.extensionClass,
                nsfw = manifestMeta.nsfw,
                contentWarning = manifestMeta.contentWarning,
                extensionLib = manifestMeta.extensionLib,
                apkSha256 = apkSha,
                jarSha256 = jarSha,
                dexCount = dexFiles.size,
                hasNativeLibs = nativeLibs.isNotEmpty(),
                nativeLibs = nativeLibs.sorted(),
            )
            outMeta.parentFile?.mkdirs()
            outMeta.writeText(gson.toJson(meta), Charsets.UTF_8)
            return meta
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    /**
     * Repairs an R8 + dex2jar bytecode artifact where an inlined no-arg constructor (`new-instance T`
     * followed by `invoke-direct java/lang/Object.<init>()V`) is emitted as `NEW java/lang/Object`
     * and subsequently passed to `PUTFIELD T.<field>` / `GETFIELD T.<field>`.
     *
     * Rewrites `NEW` and `INVOKESPECIAL` to `T` and synthesizes `public <init>()V` on `T` if R8
     * stripped it — keeping strict JVM bytecode verification enabled with zero `-noverify` flags.
     */
    private fun repairR8InlinedObjectConstructors(
        classBytesByEntry: Map<String, ByteArray>,
    ): Map<String, ByteArray> {
        val nodesByInternalName = LinkedHashMap<String, ClassNode>(classBytesByEntry.size)
        val entryByInternalName = LinkedHashMap<String, String>(classBytesByEntry.size)
        for ((entryName, bytes) in classBytesByEntry) {
            val node = ClassNode()
            runCatching { ClassReader(bytes).accept(node, 0) }.onSuccess {
                nodesByInternalName[node.name] = node
                entryByInternalName[node.name] = entryName
            }
        }
        val modifiedClasses = HashSet<String>()
        val needDefaultCtor = HashSet<String>()

        fun nextReal(insn: AbstractInsnNode?): AbstractInsnNode? {
            var cur = insn
            while (cur != null && cur.opcode < 0) cur = cur.next
            return cur
        }

        fun isInstantiable(name: String): Boolean {
            val node = nodesByInternalName[name] ?: return false
            if (name == "java/lang/Object" || name == "java/lang/Enum") return false
            if ((node.access and (Opcodes.ACC_INTERFACE or Opcodes.ACC_ABSTRACT or Opcodes.ACC_ENUM)) != 0) return false
            if (node.superName == "java/lang/Enum") return false
            return true
        }

        fun descriptorToInternalName(desc: String?): String? {
            if (desc == null || !desc.startsWith("L") || !desc.endsWith(";")) return null
            val name = desc.substring(1, desc.length - 1)
            return if (isInstantiable(name)) name else null
        }

        val needEnumCtor = HashSet<String>()
        val needContCtor = HashSet<String>()
        // Pair of (internalClassName, methodDesc) -> superInternalName
        val needForwardCtors = LinkedHashMap<Pair<String, String>, String>()

        for (cls in nodesByInternalName.values) {
            val isEnumSubclass = cls.superName == "java/lang/Enum" &&
                (cls.access and (Opcodes.ACC_INTERFACE or Opcodes.ACC_ABSTRACT)) == 0

            for (method in cls.methods) {
                var cur = method.instructions.first
                while (cur != null) {
                    val newInsn = cur as? TypeInsnNode
                    // Generic R8 + dex2jar artifact: `NEW AbstractSuper; ...; INVOKESPECIAL AbstractSuper.<init>(sig); PUTSTATIC/PUTFIELD ConcreteSub`
                    // (e.g., MangaDex `a2.<clinit>` doing `NEW p3` where `p3` is abstract and `a2 extends p3`).
                    if (newInsn != null &&
                        newInsn.opcode == Opcodes.NEW &&
                        newInsn.desc != "java/lang/Object" &&
                        newInsn.desc != "java/lang/Enum" &&
                        newInsn.desc != "kotlin/coroutines/jvm/internal/ContinuationImpl"
                    ) {
                        val superNode = nodesByInternalName[newInsn.desc]
                        if (superNode != null && (superNode.access and Opcodes.ACC_ABSTRACT) != 0) {
                            val dup = nextReal(newInsn.next)
                            if (dup?.opcode == Opcodes.DUP) {
                                var scan = nextReal(dup.next)
                                var steps = 0
                                var foundInit: MethodInsnNode? = null
                                while (scan != null && steps < 16) {
                                    if (scan is MethodInsnNode &&
                                        scan.opcode == Opcodes.INVOKESPECIAL &&
                                        scan.owner == superNode.name &&
                                        scan.name == "<init>"
                                    ) {
                                        foundInit = scan
                                        break
                                    }
                                    if (scan is TypeInsnNode && scan.opcode == Opcodes.NEW) break
                                    scan = nextReal(scan.next)
                                    steps++
                                }
                                val afterInit = nextReal(foundInit?.next)
                                if (foundInit != null &&
                                    afterInit is FieldInsnNode &&
                                    (afterInit.opcode == Opcodes.PUTSTATIC || afterInit.opcode == Opcodes.PUTFIELD)
                                ) {
                                    val target = descriptorToInternalName(afterInit.desc)
                                    if (target != null && nodesByInternalName[target]?.superName == superNode.name) {
                                        newInsn.desc = target
                                        foundInit.owner = target
                                        needForwardCtors[target to foundInit.desc] = superNode.name
                                        modifiedClasses.add(cls.name)
                                    }
                                }
                            }
                        }
                    }

                    // R8 + dex2jar artifact for ContinuationImpl subclasses whose `(Continuation)` ctor
                    // was inlined straight to `ContinuationImpl.<init>(Continuation)`.
                    if (newInsn != null &&
                        newInsn.opcode == Opcodes.NEW &&
                        newInsn.desc == "kotlin/coroutines/jvm/internal/ContinuationImpl"
                    ) {
                        val dup = nextReal(newInsn.next)
                        var scan = nextReal(dup?.next)
                        var depth = 0
                        var foundInit: MethodInsnNode? = null
                        while (scan != null && depth < 6) {
                            if (scan is MethodInsnNode &&
                                scan.opcode == Opcodes.INVOKESPECIAL &&
                                scan.owner == "kotlin/coroutines/jvm/internal/ContinuationImpl" &&
                                scan.name == "<init>" &&
                                scan.desc == "(Lkotlin/coroutines/Continuation;)V"
                            ) {
                                foundInit = scan
                                break
                            }
                            scan = nextReal(scan.next)
                            depth++
                        }
                        if (dup?.opcode == Opcodes.DUP && foundInit != null) {
                            val afterInit = nextReal(foundInit.next)
                            var inferredCont: String? = null
                            if (afterInit is VarInsnNode && afterInit.opcode == Opcodes.ASTORE) {
                                val localVar = afterInit.`var`
                                var s2 = nextReal(afterInit.next)
                                var steps = 0
                                while (s2 != null && steps < 10 && inferredCont == null) {
                                    if (s2 is VarInsnNode && s2.`var` == localVar && s2.opcode == Opcodes.ALOAD) {
                                        val n1 = nextReal(s2.next)
                                        if (n1 is FieldInsnNode &&
                                            (n1.opcode == Opcodes.GETFIELD || n1.opcode == Opcodes.PUTFIELD) &&
                                            isInstantiable(n1.owner) &&
                                            nodesByInternalName[n1.owner]?.superName == "kotlin/coroutines/jvm/internal/ContinuationImpl"
                                        ) {
                                            inferredCont = n1.owner
                                        }
                                    }
                                    s2 = nextReal(s2.next)
                                    steps++
                                }
                            }
                            if (inferredCont != null) {
                                newInsn.desc = inferredCont
                                foundInit.owner = inferredCont
                                needContCtor.add(inferredCont)
                                modifiedClasses.add(cls.name)
                            }
                        }
                    }

                    // R8 + dex2jar artifact for enum classes whose `(String, int)` ctor was inlined
                    // straight to `java/lang/Enum.<init>(Ljava/lang/String;I)V`:
                    // `NEW java/lang/Enum` inside `<clinit>` fails with `InstantiationError`.
                    if (isEnumSubclass &&
                        method.name == "<clinit>" &&
                        newInsn != null &&
                        newInsn.opcode == Opcodes.NEW &&
                        newInsn.desc == "java/lang/Enum"
                    ) {
                        var scan = nextReal(newInsn.next)
                        var depth = 0
                        var foundInit: MethodInsnNode? = null
                        while (scan != null && depth < 12) {
                            if (scan is MethodInsnNode &&
                                scan.opcode == Opcodes.INVOKESPECIAL &&
                                scan.owner == "java/lang/Enum" &&
                                scan.name == "<init>" &&
                                scan.desc == "(Ljava/lang/String;I)V"
                            ) {
                                foundInit = scan
                                break
                            }
                            if (scan is TypeInsnNode && scan.opcode == Opcodes.NEW) break
                            scan = nextReal(scan.next)
                            depth++
                        }
                        if (foundInit != null) {
                            newInsn.desc = cls.name
                            foundInit.owner = cls.name
                            needEnumCtor.add(cls.name)
                            modifiedClasses.add(cls.name)
                        }
                    }

                    if (newInsn != null && newInsn.opcode == Opcodes.NEW && newInsn.desc == "java/lang/Object") {
                        val dup = nextReal(newInsn.next)
                        val init = nextReal(dup?.next) as? MethodInsnNode
                        if (dup?.opcode == Opcodes.DUP &&
                            init != null &&
                            init.opcode == Opcodes.INVOKESPECIAL &&
                            init.owner == "java/lang/Object" &&
                            init.name == "<init>" &&
                            init.desc == "()V"
                        ) {
                            val afterInit = nextReal(init.next)
                            var inferredOwner: String? = null

                            // Case 1: Direct store to static/instance field immediately after `Object.<init>()V`
                            if (afterInit is FieldInsnNode &&
                                (afterInit.opcode == Opcodes.PUTSTATIC || afterInit.opcode == Opcodes.PUTFIELD)
                            ) {
                                inferredOwner = descriptorToInternalName(afterInit.desc)
                            }

                            // Case 2: Stored into a local variable via `ASTORE v`
                            if (inferredOwner == null && afterInit is VarInsnNode && afterInit.opcode == Opcodes.ASTORE) {
                                val localVar = afterInit.`var`
                                var scan = nextReal(afterInit.next)
                                var steps = 0
                                while (scan != null && steps < 16 && inferredOwner == null) {
                                    if (scan is VarInsnNode && scan.`var` == localVar) {
                                        if (scan.opcode == Opcodes.ASTORE) break
                                        if (scan.opcode == Opcodes.ALOAD) {
                                            val n1 = nextReal(scan.next)
                                            val n2 = nextReal(n1?.next)
                                            if (n1 is FieldInsnNode &&
                                                (n1.opcode == Opcodes.PUTSTATIC || n1.opcode == Opcodes.PUTFIELD)
                                            ) {
                                                // Value stored into a typed field
                                                inferredOwner = descriptorToInternalName(n1.desc)
                                            }
                                            if (inferredOwner == null) {
                                                val receiverField = (n1 as? FieldInsnNode) ?: (n2 as? FieldInsnNode)
                                                if (receiverField != null &&
                                                    (receiverField.opcode == Opcodes.PUTFIELD || receiverField.opcode == Opcodes.GETFIELD) &&
                                                    isInstantiable(receiverField.owner)
                                                ) {
                                                    inferredOwner = receiverField.owner
                                                }
                                            }
                                            if (inferredOwner == null && n1 is MethodInsnNode &&
                                                n1.opcode == Opcodes.INVOKEVIRTUAL &&
                                                isInstantiable(n1.owner)
                                            ) {
                                                inferredOwner = n1.owner
                                            }
                                        }
                                    }
                                    scan = nextReal(scan.next)
                                    steps++
                                }
                            }

                            if (inferredOwner != null) {
                                newInsn.desc = inferredOwner
                                init.owner = inferredOwner
                                needDefaultCtor.add(inferredOwner)
                                modifiedClasses.add(cls.name)
                            }
                        }
                    }
                    cur = cur.next
                }
            }
        }

        // Synthesize forwarding `<init>(args)V` for concrete subclasses whose ctor R8 inlined to abstract super
        for ((key, superName) in needForwardCtors) {
            val (targetName, desc) = key
            val target = nodesByInternalName[targetName] ?: continue
            val hasCtor = target.methods.any { it.name == "<init>" && it.desc == desc }
            if (!hasCtor) {
                val argTypes = org.objectweb.asm.Type.getArgumentTypes(desc)
                val ctor = MethodNode(Opcodes.ACC_PUBLIC, "<init>", desc, null, null)
                ctor.instructions.add(VarInsnNode(Opcodes.ALOAD, 0))
                var slot = 1
                for (arg in argTypes) {
                    ctor.instructions.add(VarInsnNode(arg.getOpcode(Opcodes.ILOAD), slot))
                    slot += arg.size
                }
                ctor.instructions.add(MethodInsnNode(Opcodes.INVOKESPECIAL, superName, "<init>", desc, false))
                ctor.instructions.add(InsnNode(Opcodes.RETURN))
                ctor.maxStack = slot
                ctor.maxLocals = slot
                target.methods.add(0, ctor)
                modifiedClasses.add(targetName)
                System.err.println("[CONVERT] Synthesized R8-stripped forwarding <init>$desc for $targetName (super=$superName)")
            }
        }

        // Synthesize `<init>(Continuation)V` for ContinuationImpl subclasses whose ctor R8 stripped
        for (targetName in needContCtor) {
            val target = nodesByInternalName[targetName] ?: continue
            val desc = "(Lkotlin/coroutines/Continuation;)V"
            val hasContCtor = target.methods.any { it.name == "<init>" && it.desc == desc }
            if (!hasContCtor) {
                val ctor = MethodNode(Opcodes.ACC_PUBLIC, "<init>", desc, null, null)
                ctor.instructions.add(VarInsnNode(Opcodes.ALOAD, 0))
                ctor.instructions.add(VarInsnNode(Opcodes.ALOAD, 1))
                ctor.instructions.add(
                    MethodInsnNode(
                        Opcodes.INVOKESPECIAL,
                        "kotlin/coroutines/jvm/internal/ContinuationImpl",
                        "<init>",
                        desc,
                        false,
                    ),
                )
                ctor.instructions.add(InsnNode(Opcodes.RETURN))
                ctor.maxStack = 2
                ctor.maxLocals = 2
                target.methods.add(0, ctor)
                modifiedClasses.add(targetName)
                System.err.println("[CONVERT] Synthesized R8-stripped ContinuationImpl <init>(Continuation)V for $targetName")
            }
        }

        // Synthesize `<init>(String, int)V` for enum subclasses whose ctor R8 inlined into `<clinit>`
        for (targetName in needEnumCtor) {
            val target = nodesByInternalName[targetName] ?: continue
            val hasEnumCtor = target.methods.any { it.name == "<init>" && it.desc == "(Ljava/lang/String;I)V" }
            if (!hasEnumCtor) {
                val ctor = MethodNode(Opcodes.ACC_PRIVATE, "<init>", "(Ljava/lang/String;I)V", null, null)
                ctor.instructions.add(VarInsnNode(Opcodes.ALOAD, 0))
                ctor.instructions.add(VarInsnNode(Opcodes.ALOAD, 1))
                ctor.instructions.add(VarInsnNode(Opcodes.ILOAD, 2))
                ctor.instructions.add(MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Enum", "<init>", "(Ljava/lang/String;I)V", false))
                ctor.instructions.add(InsnNode(Opcodes.RETURN))
                ctor.maxStack = 3
                ctor.maxLocals = 3
                target.methods.add(0, ctor)
                modifiedClasses.add(targetName)
                System.err.println("[CONVERT] Synthesized R8-stripped enum <init>(String,int)V for $targetName")
            }
        }

        // Recursively ensure every repaired class and any DEX superclass has a public `<init>()V`
        val ctorQueue = ArrayDeque(needDefaultCtor)
        val ctorVisited = HashSet<String>()
        while (ctorQueue.isNotEmpty()) {
            val targetName = ctorQueue.removeFirst()
            if (!ctorVisited.add(targetName)) continue
            val target = nodesByInternalName[targetName] ?: continue
            if ((target.access and Opcodes.ACC_INTERFACE) != 0) continue
            val superName = target.superName ?: "java/lang/Object"
            if (superName in nodesByInternalName) {
                ctorQueue.add(superName)
            }
            val hasNoArgCtor = target.methods.any { it.name == "<init>" && it.desc == "()V" }
            if (!hasNoArgCtor) {
                val ctor = MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null)
                ctor.instructions.add(VarInsnNode(Opcodes.ALOAD, 0))
                ctor.instructions.add(MethodInsnNode(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false))
                ctor.instructions.add(InsnNode(Opcodes.RETURN))
                ctor.maxStack = 1
                ctor.maxLocals = 1
                target.methods.add(0, ctor)
                modifiedClasses.add(targetName)
                System.err.println("[CONVERT] Synthesized R8-stripped <init>()V for $targetName (super=$superName)")
            }
        }

        if (modifiedClasses.isEmpty()) return classBytesByEntry
        val out = LinkedHashMap<String, ByteArray>(classBytesByEntry)
        for (name in modifiedClasses) {
            val node = nodesByInternalName[name] ?: continue
            val entry = entryByInternalName[name] ?: continue
            val cw = ClassWriter(0)
            node.accept(cw)
            out[entry] = cw.toByteArray()
            System.err.println("[CONVERT] Repaired R8-inlined constructor bytecode in $name")
        }
        return out
    }

    /**
     * Recomputes JVM StackMapTable frames with full awareness of the converted DEX's own class
     * hierarchy (`superName`, `interfaces`, `ACC_INTERFACE`) plus the bridge host classpath.
     *
     * `Dex2jar.computeFrames(true)` uses ASM's default `ClassWriter.getCommonSuperClass`, which
     * falls back to `java/lang/Object` whenever obfuscated extension classes (`a5`, `c1`, etc.)
     * are absent from the converter's classpath — producing `VerifyError` under strict JDK 21.
     */
    private fun recomputeFramesWithDexHierarchy(
        classBytesByEntry: Map<String, ByteArray>,
    ): Map<String, ByteArray> {
        data class TypeMeta(val superName: String?, val interfaces: List<String>, val isInterface: Boolean)

        val dexHierarchy = HashMap<String, TypeMeta>(classBytesByEntry.size)
        for (bytes in classBytesByEntry.values) {
            runCatching {
                val cr = ClassReader(bytes)
                dexHierarchy[cr.className] = TypeMeta(
                    superName = cr.superName,
                    interfaces = cr.interfaces?.toList().orEmpty(),
                    isInterface = (cr.access and Opcodes.ACC_INTERFACE) != 0,
                )
            }
        }
        val hostLoader = ApkConverter::class.java.classLoader

        fun lookupMeta(internalName: String): TypeMeta? {
            dexHierarchy[internalName]?.let { return it }
            return runCatching {
                val cls = Class.forName(internalName.replace('/', '.'), false, hostLoader)
                TypeMeta(
                    superName = cls.superclass?.name?.replace('.', '/'),
                    interfaces = cls.interfaces.map { it.name.replace('.', '/') },
                    isInterface = cls.isInterface,
                )
            }.getOrNull()
        }

        fun ancestors(internalName: String): Set<String> {
            val visited = LinkedHashSet<String>()
            val queue = ArrayDeque<String>()
            queue.add(internalName)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                if (!visited.add(cur)) continue
                val meta = lookupMeta(cur) ?: continue
                meta.superName?.let { queue.add(it) }
                queue.addAll(meta.interfaces)
            }
            visited.add("java/lang/Object")
            return visited
        }

        fun superChain(internalName: String): List<String> {
            val chain = ArrayList<String>()
            val seen = HashSet<String>()
            var cur: String? = internalName
            while (cur != null && seen.add(cur)) {
                chain.add(cur)
                if (cur == "java/lang/Object") break
                cur = lookupMeta(cur)?.superName ?: "java/lang/Object"
            }
            if (chain.lastOrNull() != "java/lang/Object") chain.add("java/lang/Object")
            return chain
        }

        fun commonSuperClass(type1: String, type2: String): String {
            if (type1 == type2) return type1
            if (type1 == "java/lang/Object" || type2 == "java/lang/Object") return "java/lang/Object"
            val a1 = ancestors(type1)
            if (type2 in a1) return type2
            val a2 = ancestors(type2)
            if (type1 in a2) return type1
            val m1 = lookupMeta(type1)
            val m2 = lookupMeta(type2)
            if (m1?.isInterface == true || m2?.isInterface == true) {
                return "java/lang/Object"
            }
            val chain1 = superChain(type1)
            val set2 = superChain(type2).toSet()
            return chain1.firstOrNull { it in set2 } ?: "java/lang/Object"
        }

        val out = LinkedHashMap<String, ByteArray>(classBytesByEntry.size)
        var recomputed = 0
        var fallbacks = 0
        for ((entryName, bytes) in classBytesByEntry) {
            val major = if (bytes.size >= 8) ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF) else 0
            if (major < 50) {
                out[entryName] = bytes
                continue
            }
            try {
                val cr = ClassReader(bytes)
                val cw = object : ClassWriter(cr, COMPUTE_FRAMES or COMPUTE_MAXS) {
                    override fun getCommonSuperClass(t1: String, t2: String): String =
                        commonSuperClass(t1, t2)
                }
                cr.accept(cw, ClassReader.SKIP_FRAMES)
                out[entryName] = cw.toByteArray()
                recomputed++
            } catch (e: Throwable) {
                out[entryName] = bytes
                fallbacks++
                System.err.println("[CONVERT] Frame recompute fallback for $entryName: ${e.message}")
            }
        }
        System.err.println("[CONVERT] Recomputed frames for $recomputed classes (fallbacks=$fallbacks)")
        return out
    }

    private fun readBounded(zip: ZipFile, entry: ZipEntry): ByteArray {
        if (entry.size > MAX_ENTRY_BYTES) {
            throw IllegalArgumentException("ZIP entry exceeds size limit: ${entry.name}")
        }
        zip.getInputStream(entry).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_ENTRY_BYTES) {
                    throw IllegalArgumentException("ZIP entry decompressed exceeds limit: ${entry.name}")
                }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
