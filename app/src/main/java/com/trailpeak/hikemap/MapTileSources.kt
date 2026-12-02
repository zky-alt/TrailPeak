package com.trailpeak.hikemap

import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.MapTileIndex

enum class MapLayerType(val displayName: String, val requiresTiandituToken: Boolean = false) {
    ESRI_SATELLITE("Esri 卫星影像 (WGS-84)"),
    ESRI_TOPO("Esri 地形图 (WGS-84)"),
    OPEN_TOPO("OpenTopoMap 等高线 (WGS-84)"),
    OSM_STANDARD("OpenStreetMap 标准图 (WGS-84)"),
    TIANDITU_SATELLITE("天地图 卫星影像 (需个人Token)", true),
    TIANDITU_TERRAIN("天地图 地形晕渲 (需个人Token)", true),
    CUSTOM_XYZ("自定义 XYZ 图源")
}

object MapTileSources {

    fun createTileSource(
        layerType: MapLayerType,
        tiandituToken: String = "",
        customXyzUrl: String = ""
    ): OnlineTileSourceBase {
        return when (layerType) {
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

            MapLayerType.ESRI_TOPO -> object : OnlineTileSourceBase(
                "EsriWorldTopo", 1, 18, 256, ".jpg",
                arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Topo_Map/MapServer/tile/")
            ) {
                override fun getTileURLString(pMapTileIndex: Long): String {
                    val z = MapTileIndex.getZoom(pMapTileIndex)
                    val x = MapTileIndex.getX(pMapTileIndex)
                    val y = MapTileIndex.getY(pMapTileIndex)
                    return "${baseUrl}$z/$y/$x"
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

            MapLayerType.TIANDITU_SATELLITE -> createTiandituSource(
                name = "TiandituImg",
                layer = "img_w",
                layerCode = "img",
                maxZoom = 18,
                token = tiandituToken
            )

            MapLayerType.TIANDITU_TERRAIN -> createTiandituSource(
                name = "TiandituTer",
                layer = "ter_w",
                layerCode = "ter",
                maxZoom = 14,
                token = tiandituToken
            )

            MapLayerType.CUSTOM_XYZ -> {
                val template = customXyzUrl.ifBlank {
                    "https://tile.openstreetmap.org/{z}/{x}/{y}.png"
                }
                object : OnlineTileSourceBase(
                    "CustomXYZ", 1, 19, 256, ".png", arrayOf(template)
                ) {
                    override fun getTileURLString(pMapTileIndex: Long): String {
                        val z = MapTileIndex.getZoom(pMapTileIndex).toString()
                        val x = MapTileIndex.getX(pMapTileIndex).toString()
                        val y = MapTileIndex.getY(pMapTileIndex).toString()
                        return template
                            .replace("{z}", z)
                            .replace("{x}", x)
                            .replace("{y}", y)
                    }
                }
            }
        }
    }

    private fun createTiandituSource(
        name: String,
        layer: String,
        layerCode: String,
        maxZoom: Int,
        token: String
    ): OnlineTileSourceBase {
        val servers = (0..7).map { "https://t$it.tianditu.gov.cn/" }.toTypedArray()
        return object : OnlineTileSourceBase(name, 1, maxZoom, 256, ".png", servers) {
            override fun getTileURLString(pMapTileIndex: Long): String {
                val z = MapTileIndex.getZoom(pMapTileIndex)
                val x = MapTileIndex.getX(pMapTileIndex)
                val y = MapTileIndex.getY(pMapTileIndex)
                return "${baseUrl}${layer}/wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0" +
                    "&LAYER=${layerCode}&STYLE=default&TILEMATRIXSET=w&FORMAT=tiles" +
                    "&TILEMATRIX=$z&TILEROW=$y&TILECOL=$x&tk=$token"
            }
        }
    }
}
