package xyz.mpv.rex.kang.catalog

import androidx.room.TypeConverter

class CatalogConverters {
  @TypeConverter fun catalogType(value: String): CatalogType = CatalogType.valueOf(value)
  @TypeConverter fun catalogType(value: CatalogType): String = value.name
  @TypeConverter fun availability(value: String): CatalogAvailability = CatalogAvailability.valueOf(value)
  @TypeConverter fun availability(value: CatalogAvailability): String = value.name
}
