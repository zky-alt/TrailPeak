package com.trailpeak.hikemap

import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.MapTileIndex

enum class MapLayerType(
    val displayName: String,
    val isGcj02: Boolean = false,
    val requiresTiandituToken: Boolean = false
) {
    AMAP_SATELLITE("高德卫星影像 (自动纠偏)", isGcj02 = true),
    AMAP_ROAD("高德标准地图 (自动纠偏)", isGcj02 = true),
    OPEN_TOPO("OpenTopoMap 等高线地形 (WGS-84)"),
    OSM_STANDARD("OpenStreetMap 标准图 (WGS-84)"),
    ESRI_SATELLITE("Esri 高清卫星 (WGS-84)"),
    TIANDITU_TERRAIN("天地图 地形晕渲 (需Token)", requiresTiandituToken = true)
}

enum class OverlayLayerType(val displayName: String) {
    NONE("关闭叠加图层"),
    OPEN_TOPO_CONTOUR("等高线地形叠加"),
    AMAP_ROAD_NET("高德路网标注叠加"),
    ESRI_SAT_OVERLAY("Esri 卫星叠加")
}

object MapTileSources {

    fun createBaseSource(layer: MapLayerType, tiandituToken: String = ""): OnlineTileSourceBase {
        return when (layer) {
            MapLayerType.AMAP_SATELLITE -> object : OnlineTileSourceBase(
                "AmapSat", 3, 18, 256, ".jpg",
                arrayOf(
                    "https://webst01.is.autonavi.com/appmaptile?style=6",
                    "https://webst02.is.autonavi.com/appmaptile?style=6",
                    "https://webst03.is.autonavi.com/appmaptile?style=6",
                    "https://webst04.is.autonavi.com/appmaptile?style=6"
                )
            ) {
                override fun getTileURLString(pMapTileIndex: Long): String {
                    val z = MapTileIndex.getZoom(pMapTileIndex)
                    val x = MapTileIndex.getX(pMapTileIndex)
                    val y = MapTileIndex.getY(pMapTileIndex)
                    return "${baseUrl}&x=$x&y=$y&z=$z"
                }
            }

            MapLayerType.AMAP_ROAD -> object : OnlineTileSourceBase(
                "AmapRoad", 3, 18, 256, ".png",
                arrayOf(
                    "https://webrd01.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=7",
                    "https://webrd02.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=7",
                    "https://webrd03.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=7",
                    "https://webrd04.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=7"
                )
            ) {
                override fun getTileURLString(pMapTileIndex: Long): String {
                    val z = MapTileIndex.getZoom(pMapTileIndex)
                    val x = MapTileIndex.getX(pMapTileIndex)
                    val y = MapTileIndex.getY(pMapTileIndex)
                    return "${baseUrl}&x=$x&y=$y&z=$z"
                }
            }

            MapLayerType.OPEN_TOPO -> object : OnlineTileSourceBase(
                "OpenTopoMap", 1, 17, 256, ".png",
                arrayOf(
                    "https://a.tile.opentopomap.org/",
                    "https://b.tile.opentopomap.org/",
                    "https://c.tile.opentopomap.org/"
                )
            ) {
                override fun getTileURLString(pMapTileIndex: Long): String {
                    val z = MapTileIndex.getZoom(pMapTileIndex)
                    val x = MapTileIndex.getX(pMapTileIndex)
                    val y = MapTileIndex.getY(pMapTileIndex)
                    return "${baseUrl}$z/$x/$y.png"
                }
            }

            MapLayerType.OSM_STANDARD -> object : OnlineTileSourceBase(
                "OSMStandard", 1, 19, 256, ".png",
                arrayOf("https://tile.openstreetmap.org/")
            ) {
                override fun getTileURLString(pMapTileIndex: Long): String {
                    val z = MapTileIndex.getZoom(pMapTileIndex)
                    val x = MapTileIndex.getX(pMapTileIndex)
                    val y = MapTileIndex.getY(pMapTileIndex)
                    return "${baseUrl}$z/$x/$y.png"
                }
            }

            MapLayerType.ESRI_SATELLITE -> object : OnlineTileSourceBase(
                "EsriWorldImagery", 1, 18, 256, ".jpg",
                arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/")
            ) {
                override fun getTileURLString(pMapTileIndex: Long): String {
                    val z = MapTileIndex.getZoom(pMapTileIndex)
                    val x = MapTileIndex.getX(pMapTileIndex)
                    val y = MapTileIndex.getY(pMapTileIndex)
                    return "${baseUrl}$z/$y/$x"
                }
            }

            MapLayerType.TIANDITU_TERRAIN -> {
                val servers = (0..7).map { "https://t$it.tianditu.gov.cn/" }.toTypedArray()
                object : OnlineTileSourceBase("TiandituTer", 1, 14, 256, ".png", servers) {
                    override fun getTileURLString(pMapTileIndex: Long): String {
                        val z = MapTileIndex.getZoom(pMapTileIndex)
                        val x = MapTileIndex.getX(pMapTileIndex)
                        val y = MapTileIndex.getY(pMapTileIndex)
                        return "${baseUrl}ter_w/wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0" +
                            "&LAYER=ter&STYLE=default&TILEMATRIXSET=w&FORMAT=tiles" +
                            "&TILEMATRIX=$z&TILEROW=$y&TILECOL=$x&tk=$tiandituToken"
                    }
                }
            }
        }
    }

    fun createOverlaySource(type: OverlayLayerType): OnlineTileSourceBase? {
        return when (type) {
            OverlayLayerType.NONE -> null
            OverlayLayerType.OPEN_TOPO_CONTOUR -> createBaseSource(MapLayerType.OPEN_TOPO)
            OverlayLayerType.ESRI_SAT_OVERLAY -> createBaseSource(MapLayerType.ESRI_SATELLITE)
            OverlayLayerType.AMAP_ROAD_NET -> object : OnlineTileSourceBase(
                "AmapRoadNet", 3, 18, 256, ".png",
                arrayOf(
                    "https://webst01.is.autonavi.com/appmaptile?style=8",
                    "https://webst02.is.autonavi.com/appmaptile?style=8"
                )
            ) {
                override fun getTileURLString(pMapTileIndex: Long): String {
                    val z = MapTileIndex.getZoom(pMapTileIndex)
                    val x = MapTileIndex.getX(pMapTileIndex)
                    val y = MapTileIndex.getY(pMapTileIndex)
                    return "${baseUrl}&x=$x&y=$y&z=$z"
                }
            }
        }
    }
}
