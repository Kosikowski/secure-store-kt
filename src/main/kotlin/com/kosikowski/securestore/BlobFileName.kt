package com.kosikowski.securestore

/**
 * Checks a blob name that is used as the name of its file. It must name a file directly inside the
 * blob directory: a path separator or ".." would address a file elsewhere in the app's storage, and
 * "" or "." the blob directory itself.
 *
 * @throws IllegalArgumentException if [fileName] is not a plain file name
 */
internal fun requireBlobFileName(fileName: String) {
    require(fileName.isNotEmpty()) { "Blob file name must not be empty" }
    require(fileName != "." && fileName != "..") { "Blob file name must not be '.' or '..'" }
    require(fileName.none { it == '/' || it == NUL }) { "Blob file name must not contain '/' or a NUL character" }
}

private const val NUL = '\u0000'
