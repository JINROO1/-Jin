package com.example.engine

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Importador de proyectos externos mediante Storage Access Framework (OpenDocumentTree)
 * sin requerir permisos amplios de almacenamiento. Copia archivos al workspace confinado
 * para que las herramientas nativas en Rust puedan inspeccionar/editar el proyecto real.
 */
object WorkspaceImporter {
    private const val MAX_FILES = 350
    private const val MAX_FILE_BYTES = 4L * 1024L * 1024L
    private val SKIP_DIRS = setOf("node_modules", "build", ".gradle", "target", "__pycache__", ".cache")

    data class ImportResult(val ok: Boolean, val filesCopied: Int, val message: String)

    suspend fun importDocumentTree(
        context: Context,
        treeUri: Uri,
        workspaceDir: File,
        onProgress: (String) -> Unit
    ): ImportResult = withContext(Dispatchers.IO) {
        runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootCanonical = workspaceDir.apply { mkdirs() }.canonicalPath
            val queue = ArrayDeque<Pair<String, File>>()
            queue.add(rootDocId to workspaceDir)
            var copied = 0
            val copyBuf = ByteArray(16 * 1024)

            while (queue.isNotEmpty() && copied < MAX_FILES) {
                val (parentId, targetFolder) = queue.removeFirst()
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE
                )
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext() && copied < MAX_FILES) {
                        val docId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2) ?: ""
                        val size = cursor.getLong(3)

                        if (name.contains("..") || name.contains('/')) continue
                        val dest = File(targetFolder, name)
                        val destCanon = dest.canonicalPath
                        if (!destCanon.startsWith("$rootCanonical/") && destCanon != rootCanonical) continue

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (name in SKIP_DIRS) continue
                            dest.mkdirs()
                            queue.add(docId to dest)
                        } else {
                            if (size > MAX_FILE_BYTES) continue
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            runCatching {
                                context.contentResolver.openInputStream(docUri)?.use { input ->
                                    dest.parentFile?.mkdirs()
                                    FileOutputStream(dest).use { out ->
                                        while (true) {
                                            val n = input.read(copyBuf)
                                            if (n <= 0) break
                                            out.write(copyBuf, 0, n)
                                        }
                                    }
                                    copied++
                                    if (copied % 25 == 0) onProgress("importando ($copied archivos)…")
                                }
                            }
                        }
                    }
                }
            }
            ImportResult(
                ok = true,
                filesCopied = copied,
                message = "importados $copied archivos en el workspace" + if (copied >= MAX_FILES) " (tope $MAX_FILES alcanzado)" else ""
            )
        }.getOrElse { e ->
            ImportResult(ok = false, filesCopied = 0, message = "error importando carpeta: ${e.message}")
        }
    }

    /**
     * Exporta / sincroniza los archivos del workspace de vuelta a una carpeta SAF elegida por el usuario.
     */
    suspend fun exportWorkspaceToTree(
        context: Context,
        treeUri: Uri,
        workspaceDir: File,
        onProgress: (String) -> Unit
    ): ImportResult = withContext(Dispatchers.IO) {
        runCatching {
            if (!workspaceDir.exists()) {
                return@withContext ImportResult(false, 0, "el workspace está vacío")
            }
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            val folderCache = mutableMapOf<String, Uri>("" to rootDocUri)
            var exported = 0
            val copyBuf = ByteArray(16 * 1024)

            val files = workspaceDir.walkTopDown()
                .onEnter { dir -> dir.name !in SKIP_DIRS && dir.name != ".git" }
                .filter { it.isFile && it.length() <= MAX_FILE_BYTES }
                .take(MAX_FILES)
                .toList()

            for (file in files) {
                val rel = file.relativeTo(workspaceDir).path.replace('\\', '/')
                val segments = rel.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
                if (segments.isEmpty()) continue
                val fileName = segments.last()
                val parentPath = segments.dropLast(1).joinToString("/")

                val parentUri = ensureTreePath(context, treeUri, segments.dropLast(1), folderCache)
                    ?: continue
                val existingDocUri = findChildDocUri(context, treeUri, parentUri, fileName)
                val targetUri = existingDocUri ?: DocumentsContract.createDocument(
                    context.contentResolver,
                    parentUri,
                    guessMime(fileName),
                    fileName
                ) ?: continue

                runCatching {
                    context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                        file.inputStream().use { input ->
                            while (true) {
                                val n = input.read(copyBuf)
                                if (n <= 0) break
                                out.write(copyBuf, 0, n)
                            }
                        }
                    }
                    exported++
                    if (exported % 20 == 0) onProgress("exportando ($exported/${files.size})…")
                }
            }
            ImportResult(
                ok = true,
                filesCopied = exported,
                message = "exportados $exported archivos a la carpeta seleccionada"
            )
        }.getOrElse { e ->
            ImportResult(false, 0, "error exportando workspace: ${e.message}")
        }
    }

    private fun ensureTreePath(
        context: Context,
        treeUri: Uri,
        dirs: List<String>,
        cache: MutableMap<String, Uri>
    ): Uri? {
        var currentPath = ""
        var currentUri = cache[""] ?: return null
        for (dirName in dirs) {
            val nextPath = if (currentPath.isEmpty()) dirName else "$currentPath/$dirName"
            val cached = cache[nextPath]
            if (cached != null) {
                currentUri = cached
                currentPath = nextPath
                continue
            }
            val found = findChildDocUri(context, treeUri, currentUri, dirName, wantDir = true)
            val created = found ?: DocumentsContract.createDocument(
                context.contentResolver,
                currentUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                dirName
            ) ?: return null
            cache[nextPath] = created
            currentUri = created
            currentPath = nextPath
        }
        return currentUri
    }

    private fun findChildDocUri(
        context: Context,
        treeUri: Uri,
        parentUri: Uri,
        name: String,
        wantDir: Boolean = false
    ): Uri? {
        val parentDocId = DocumentsContract.getDocumentId(parentUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        context.contentResolver.query(childrenUri, proj, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val docId = c.getString(0) ?: continue
                val disp = c.getString(1) ?: continue
                val mime = c.getString(2) ?: ""
                if (disp == name) {
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    if (isDir == wantDir) {
                        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    }
                }
            }
        }
        return null
    }

    private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "kt", "java", "rs", "py", "js", "ts", "tsx", "jsx", "c", "h", "cpp", "sh", "md", "txt", "toml", "yaml", "yml", "gradle", "kts" -> "text/plain"
        "json" -> "application/json"
        "xml" -> "application/xml"
        "html" -> "text/html"
        "css" -> "text/css"
        else -> "application/octet-stream"
    }
}
