package xyz.mpv.rex.kang.recording

import android.net.Uri
import `is`.xyz.mpv.MPVLib
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.ui.browser.networkstreaming.proxy.NetworkStreamingProxy
import java.io.File

internal fun mpvIsShowingMovingVideo(): Boolean =
  MPVLib.getPropertyBoolean("pause") == false &&
    MPVLib.getPropertyBoolean("paused-for-cache") != true &&
    MPVLib.getPropertyBoolean("seeking") != true &&
    MPVLib.getPropertyBoolean("core-idle") != true &&
    MPVLib.getPropertyBoolean("eof-reached") != true &&
    (MPVLib.getPropertyInt("video-params/w") ?: 0) > 0 &&
    MPVLib.getPropertyBoolean("current-tracks/video/image") != true

internal fun flightPlaybackReference(path: String?, fallback: Uri?): WatchedVideo? {
  val smb = NetworkStreamingProxy.smbMediaReference(path) ?: SmbMediaReference.fromUri(fallback)
  if (smb != null) return WatchedVideo(smb.toUri().toString(), smb.path.substringAfterLast('/'))
  val uri = when {
    path.isNullOrEmpty() -> fallback
    path.startsWith('/') -> Uri.fromFile(File(path))
    else -> Uri.parse(path).takeIf { it.scheme in listOf("file", "content") } ?: fallback
  } ?: return null
  if (uri.scheme != "file" && uri.scheme != "content") return null
  return WatchedVideo(uri.toString(), uri.lastPathSegment.orEmpty().substringAfterLast('/').ifBlank { "视频" })
}
