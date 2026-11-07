package xyz.mpv.rex.database.converters

import androidx.room.TypeConverter
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.domain.network.SmbAuthMode

/**
 * Type converter for NetworkProtocol enum
 */
class NetworkProtocolConverter {
  @TypeConverter
  fun fromNetworkProtocol(protocol: NetworkProtocol): String = protocol.name

  @TypeConverter
  fun toNetworkProtocol(value: String): NetworkProtocol = NetworkProtocol.valueOf(value)
}
