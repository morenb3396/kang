package xyz.mpv.rex.domain.network

import android.net.Uri

/** Stable, credential-free identity for a media file on a saved SMB connection. */
data class SmbMediaReference(val connectionId: Long, val path: String) {
  fun toUri(): Uri = Uri.Builder().scheme(SCHEME).authority(connectionId.toString()).apply {
    path.replace('\\', '/').split('/').filter(String::isNotEmpty).forEach { appendPath(it) }
  }.build()

  companion object {
    const val SCHEME = "kang-smb"

    fun fromUri(uri: Uri?): SmbMediaReference? {
      if (uri?.scheme != SCHEME) return null
      val id = uri.encodedAuthority?.toLongOrNull()?.takeIf { it > 0 } ?: return null
      val segments = uri.pathSegments
      if (segments.isEmpty() || segments.any { it == "." || it == ".." || '/' in it || '\\' in it }) return null
      return SmbMediaReference(id, segments.joinToString("/"))
    }

    fun mediaIdentifier(connectionId: Long, path: String): String =
      "network_${connectionId}_${path.hashCode()}"
  }
}
