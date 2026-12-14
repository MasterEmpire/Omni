package com.omni.plugin.terrastudio.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class PrefabSpec(
    val id: String,
    val name: String,
    val emoji: String,
    val category: String,
    val footprintW: Float,
    val footprintD: Float,
    val previewHeight: Float,
    val defaultPrimary: String,
    val defaultAccent: String
)

data class StudioItem(
    val id: String,
    val prefabId: String,
    val x: Float,
    val y: Float = 0f,
    val z: Float,
    val rotY: Float = 0f,
    val scale: Float = 1f,
    val primaryColor: String,
    val accentColor: String,
    val customText: String = "TERRA CAFE",
    val glbFile: String = ""
)

data class AtmosphereConfig(
    val presetId: String = "day",
    val night: Boolean = false,
    val skyTop: String = "#3085EA",
    val skyHorizon: String = "#ADD6F5",
    val ground: String = "#2E3840",
    val sunEnergy: Float = 1.25f,
    val ambientEnergy: Float = 0.75f,
    val fogEnabled: Boolean = false,
    val fogColor: String = "#64748B",
    val fogDensity: Float = 0.006f
)

data class CityBlueprint(
    val id: String,
    val name: String = "New Bole District",
    val groundSize: Float = 90f,
    val groundColor: String = "#333840",
    val spawnX: Float = 0f,
    val spawnY: Float = 1.5f,
    val spawnZ: Float = 14f,
    val atmosphere: AtmosphereConfig = AtmosphereConfig(),
    val items: List<StudioItem> = emptyList()
)

object StudioCatalog {
    val prefabs = listOf(
        PrefabSpec("road_straight", "Road", "🛣️", "Streets", 12f, 8f, 0.15f, "#1E222B", "#FBBF24"),
        PrefabSpec("plaza_tile", "Plaza", "⬜", "Streets", 12f, 12f, 0.2f, "#475569", "#94A3B8"),
        PrefabSpec("cafe_walkin", "Walk-In Cafe", "☕", "Buildings", 15f, 11f, 4.8f, "#1E293B", "#10B981"),
        PrefabSpec("tower_block", "Building", "🏢", "Buildings", 10f, 11f, 13f, "#334155", "#38BDF8"),
        PrefabSpec("house_pitched", "House", "🏠", "Buildings", 8f, 8f, 5.5f, "#E2E8F0", "#EF4444"),
        PrefabSpec("retro_car", "Car / Taxi", "🚕", "Life", 3.8f, 1.9f, 1.4f, "#F59E0B", "#38BDF8"),
        PrefabSpec("tree_acacia", "Tree", "🌳", "Life", 3.2f, 3.2f, 4.6f, "#22C55E", "#6B4423"),
        PrefabSpec("street_lamp", "Lamp", "💡", "Life", 1.2f, 1.2f, 4.5f, "#FDE68A", "#1E293B"),
        PrefabSpec("bench_seat", "Seat", "🪑", "Life", 2.2f, 1.0f, 0.8f, "#10B981", "#78350F"),
        PrefabSpec("neon_sign", "Sign", "🪧", "Props", 4.0f, 0.6f, 2.5f, "#34D399", "#0F172A"),
        PrefabSpec("glb_prop", "GLB Prop", "📦", "Props", 4.0f, 4.0f, 3.0f, "#A855F7", "#E2E8F0")
    )

    val colorSwatches = listOf(
        "#10B981", "#38BDF8", "#F59E0B", "#F43F5E",
        "#A855F7", "#E2E8F0", "#334155", "#1E222B",
        "#D97706", "#22C55E", "#3B82F6", "#9A3412"
    )

    val atmospherePresets = mapOf(
        "day" to AtmosphereConfig(
            presetId = "day",
            night = false,
            skyTop = "#3085EA",
            skyHorizon = "#ADD6F5",
            ground = "#2E3840",
            sunEnergy = 1.25f,
            ambientEnergy = 0.75f,
            fogEnabled = false
        ),
        "sunset" to AtmosphereConfig(
            presetId = "sunset",
            night = false,
            skyTop = "#3B2667",
            skyHorizon = "#FB923C",
            ground = "#261C2C",
            sunEnergy = 1.05f,
            ambientEnergy = 0.68f,
            fogEnabled = true,
            fogColor = "#F97316",
            fogDensity = 0.005f
        ),
        "night" to AtmosphereConfig(
            presetId = "night",
            night = true,
            skyTop = "#070B1E",
            skyHorizon = "#2D1645",
            ground = "#090D16",
            sunEnergy = 0.45f,
            ambientEnergy = 0.50f,
            fogEnabled = true,
            fogColor = "#1E1B3A",
            fogDensity = 0.008f
        )
    )

    fun findPrefab(id: String): PrefabSpec = prefabs.find { it.id == id } ?: prefabs.first()

    fun starterBlueprint(): CityBlueprint {
        return CityBlueprint(
            id = "city_${System.currentTimeMillis()}",
            name = "Bole Studio District",
            groundSize = 84f,
            groundColor = "#2A303B",
            spawnX = 0f,
            spawnY = 1.5f,
            spawnZ = 14f,
            atmosphere = atmospherePresets["sunset"]!!,
            items = listOf(
                StudioItem("i1", "road_straight", 0f, 0f, 12f, 0f, 1f, "#1A1E26", "#FBBF24"),
                StudioItem("i2", "road_straight", -12f, 0f, 12f, 0f, 1f, "#1A1E26", "#FBBF24"),
                StudioItem("i3", "road_straight", 12f, 0f, 12f, 0f, 1f, "#1A1E26", "#FBBF24"),
                StudioItem("i4", "plaza_tile", 0f, 0f, 2f, 0f, 1f, "#3B4252", "#94A3B8"),
                StudioItem("i5", "cafe_walkin", 0f, 0f, -10f, 0f, 1f, "#1E293B", "#10B981", "BOLE CAFE"),
                StudioItem("i6", "tower_block", -16f, 0f, -10f, 0f, 1f, "#26334D", "#F43F5E"),
                StudioItem("i7", "tower_block", 16f, 0f, -10f, 0f, 1f, "#312E81", "#38BDF8"),
                StudioItem("i8", "retro_car", 5f, 0f, 12f, 180f, 1f, "#F59E0B", "#38BDF8"),
                StudioItem("i9", "tree_acacia", -9f, 0f, 4f, 0f, 1f, "#22C55E", "#6B4423"),
                StudioItem("i10", "tree_acacia", 9f, 0f, 4f, 0f, 1f, "#22C55E", "#6B4423"),
                StudioItem("i11", "street_lamp", -7f, 0f, 7f, 0f, 1f, "#FDE68A", "#1E293B"),
                StudioItem("i12", "street_lamp", 7f, 0f, 7f, 0f, 1f, "#FDE68A", "#1E293B"),
                StudioItem("i13", "bench_seat", -4f, 0f, 4f, 0f, 1f, "#10B981", "#78350F")
            )
        )
    }
}

object StudioJsonCodec {
    fun compileToTerraJson(bp: CityBlueprint, pretty: Boolean = true): String {
        val root = JSONObject()
        root.put("name", bp.name)
        root.put("spawn", jsonArr(bp.spawnX, bp.spawnY, bp.spawnZ))

        val atmo = JSONObject().apply {
            put("night", bp.atmosphere.night)
            put("sky_top", bp.atmosphere.skyTop)
            put("sky_horizon", bp.atmosphere.skyHorizon)
            put("ground", bp.atmosphere.ground)
            put("sun_energy", bp.atmosphere.sunEnergy.toDouble())
            put("ambient_energy", bp.atmosphere.ambientEnergy.toDouble())
            put("fog_enabled", bp.atmosphere.fogEnabled)
            put("fog_color", bp.atmosphere.fogColor)
            put("fog_density", bp.atmosphere.fogDensity.toDouble())
        }
        root.put("atmosphere", atmo)

        val nodes = JSONArray()
        // Base ground slab
        nodes.put(
            boxNode(
                pos = Triple(0f, -0.5f, 0f),
                size = Triple(bp.groundSize, 1.0f, bp.groundSize),
                color = bp.groundColor
            )
        )

        bp.items.forEach { item ->
            nodes.put(compileItemGroup(item))
        }
        root.put("nodes", nodes)

        // Embed studio metadata so any Terra JSON exported by Studio can be re-opened cleanly
        val studioMeta = JSONObject().apply {
            put("id", bp.id)
            put("groundSize", bp.groundSize.toDouble())
            put("groundColor", bp.groundColor)
            put("presetId", bp.atmosphere.presetId)
            put("items", JSONArray().apply {
                bp.items.forEach { itItem ->
                    put(JSONObject().apply {
                        put("id", itItem.id)
                        put("prefabId", itItem.prefabId)
                        put("x", itItem.x.toDouble())
                        put("y", itItem.y.toDouble())
                        put("z", itItem.z.toDouble())
                        put("rotY", itItem.rotY.toDouble())
                        put("scale", itItem.scale.toDouble())
                        put("primaryColor", itItem.primaryColor)
                        put("accentColor", itItem.accentColor)
                        put("customText", itItem.customText)
                        put("glbFile", itItem.glbFile)
                    })
                }
            })
        }
        root.put("terra_studio", studioMeta)

        return if (pretty) root.toString(2) else root.toString()
    }

    fun tryDecodeStudioBlueprint(rawJson: String): CityBlueprint? {
        return try {
            val root = JSONObject(rawJson)
            val meta = root.optJSONObject("terra_studio") ?: return null
            val spawnArr = root.optJSONArray("spawn")
            val atmoObj = root.optJSONObject("atmosphere")

            val atmo = AtmosphereConfig(
                presetId = meta.optString("presetId", if (atmoObj?.optBoolean("night") == true) "night" else "day"),
                night = atmoObj?.optBoolean("night", false) ?: false,
                skyTop = atmoObj?.optString("sky_top", "#3085EA") ?: "#3085EA",
                skyHorizon = atmoObj?.optString("sky_horizon", "#ADD6F5") ?: "#ADD6F5",
                ground = atmoObj?.optString("ground", "#2E3840") ?: "#2E3840",
                sunEnergy = atmoObj?.optDouble("sun_energy", 1.25)?.toFloat() ?: 1.25f,
                ambientEnergy = atmoObj?.optDouble("ambient_energy", 0.75)?.toFloat() ?: 0.75f,
                fogEnabled = atmoObj?.optBoolean("fog_enabled", false) ?: false,
                fogColor = atmoObj?.optString("fog_color", "#64748B") ?: "#64748B",
                fogDensity = atmoObj?.optDouble("fog_density", 0.006)?.toFloat() ?: 0.006f
            )

            val items = mutableListOf<StudioItem>()
            val arr = meta.optJSONArray("items") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                items.add(
                    StudioItem(
                        id = o.getString("id"),
                        prefabId = o.getString("prefabId"),
                        x = o.optDouble("x", 0.0).toFloat(),
                        y = o.optDouble("y", 0.0).toFloat(),
                        z = o.optDouble("z", 0.0).toFloat(),
                        rotY = o.optDouble("rotY", 0.0).toFloat(),
                        scale = o.optDouble("scale", 1.0).toFloat(),
                        primaryColor = o.optString("primaryColor", "#10B981"),
                        accentColor = o.optString("accentColor", "#38BDF8"),
                        customText = o.optString("customText", "TERRA"),
                        glbFile = o.optString("glbFile", "")
                    )
                )
            }

            CityBlueprint(
                id = meta.optString("id", "city_${System.currentTimeMillis()}"),
                name = root.optString("name", "Imported District"),
                groundSize = meta.optDouble("groundSize", 84.0).toFloat(),
                groundColor = meta.optString("groundColor", "#2A303B"),
                spawnX = spawnArr?.optDouble(0, 0.0)?.toFloat() ?: 0f,
                spawnY = spawnArr?.optDouble(1, 1.5)?.toFloat() ?: 1.5f,
                spawnZ = spawnArr?.optDouble(2, 14.0)?.toFloat() ?: 14f,
                atmosphere = atmo,
                items = items
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun compileItemGroup(item: StudioItem): JSONObject {
        val children = JSONArray()
        val p = item.primaryColor
        val a = item.accentColor

        when (item.prefabId) {
            "road_straight" -> {
                children.put(boxNode(Triple(0f, 0.02f, 0f), Triple(12f, 0.05f, 8f), p))
                children.put(boxNode(Triple(-3.2f, 0.05f, 0f), Triple(2.6f, 0.02f, 0.35f), a))
                children.put(boxNode(Triple(3.2f, 0.05f, 0f), Triple(2.6f, 0.02f, 0.35f), a))
                children.put(boxNode(Triple(0f, 0.04f, -3.85f), Triple(12f, 0.04f, 0.3f), "#94A3B8"))
                children.put(boxNode(Triple(0f, 0.04f, 3.85f), Triple(12f, 0.04f, 0.3f), "#94A3B8"))
            }
            "plaza_tile" -> {
                children.put(boxNode(Triple(0f, 0.03f, 0f), Triple(12f, 0.07f, 12f), p))
                children.put(boxNode(Triple(0f, 0.07f, 0f), Triple(5.5f, 0.03f, 5.5f), a))
            }
            "cafe_walkin" -> {
                children.put(boxNode(Triple(0f, 0.1f, 0f), Triple(15f, 0.2f, 11f), "#5C4028"))
                children.put(boxNode(Triple(0f, 2.3f, -5.3f), Triple(15f, 4.4f, 0.4f), p))
                children.put(boxNode(Triple(-7.3f, 2.3f, 0f), Triple(0.4f, 4.4f, 11f), p))
                children.put(boxNode(Triple(7.3f, 2.3f, 0f), Triple(0.4f, 4.4f, 11f), p))
                children.put(glassNode(Triple(-4.8f, 2.3f, 5.3f), Triple(4.8f, 4.4f, 0.2f), "#38BDF8"))
                children.put(glassNode(Triple(4.8f, 2.3f, 5.3f), Triple(4.8f, 4.4f, 0.2f), "#38BDF8"))
                children.put(boxNode(Triple(0f, 4.65f, 0f), Triple(16.2f, 0.35f, 12.2f), "#0F172A"))
                children.put(glowNode(Triple(0f, 4.88f, 5.9f), Triple(15.6f, 0.12f, 0.15f), a, 2.2f))
                children.put(labelNode(Triple(0f, 5.55f, 5.8f), item.customText.ifBlank { "TERRA CAFE" }, 72, a))
                children.put(boxNode(Triple(-3.5f, 0.6f, -3.2f), Triple(5.2f, 1.0f, 1.0f), "#3F2616"))
                children.put(seatNode(Triple(-2.6f, 0.3f, 0.6f), Triple(0.65f, 0.45f, 0.65f), a))
                children.put(seatNode(Triple(2.6f, 0.3f, 0.6f), Triple(0.65f, 0.45f, 0.65f), a))
                children.put(lightNode(Triple(0f, 3.8f, 0f), "#FDE68A", 2.0f, 15f))
            }
            "tower_block" -> {
                children.put(boxNode(Triple(0f, 6.2f, 0f), Triple(10f, 12.4f, 11f), p))
                children.put(boxNode(Triple(0f, 12.55f, 0f), Triple(10.5f, 0.25f, 11.5f), "#0F172A"))
                children.put(glowNode(Triple(0f, 12.75f, 5.55f), Triple(10.2f, 0.14f, 0.14f), a, 2.0f))
                children.put(glassNode(Triple(0f, 4.2f, 5.55f), Triple(7.6f, 1.4f, 0.12f), a))
                children.put(glassNode(Triple(0f, 7.2f, 5.55f), Triple(7.6f, 1.4f, 0.12f), a))
                children.put(glassNode(Triple(0f, 10.2f, 5.55f), Triple(7.6f, 1.4f, 0.12f), a))
            }
            "house_pitched" -> {
                children.put(boxNode(Triple(0f, 1.9f, 0f), Triple(8f, 3.8f, 8f), p))
                children.put(prismNode(Triple(0f, 4.9f, 0f), Triple(8.8f, 2.3f, 8.8f), a))
                children.put(boxNode(Triple(0f, 1.1f, 4.05f), Triple(1.4f, 2.2f, 0.12f), "#451A03"))
                children.put(glassNode(Triple(-2.3f, 2.1f, 4.05f), Triple(1.5f, 1.2f, 0.12f), "#38BDF8"))
                children.put(glassNode(Triple(2.3f, 2.1f, 4.05f), Triple(1.5f, 1.2f, 0.12f), "#38BDF8"))
            }
            "retro_car" -> {
                children.put(boxNode(Triple(0f, 0.55f, 0f), Triple(3.8f, 0.7f, 1.8f), p, metallic = 0.5f, roughness = 0.3f))
                children.put(glassNode(Triple(-0.15f, 1.15f, 0f), Triple(2.0f, 0.65f, 1.6f), a))
                for (wx in listOf(-1.15f, 1.15f)) {
                    for (wz in listOf(-0.92f, 0.92f)) {
                        children.put(JSONObject().apply {
                            put("type", "cylinder")
                            put("pos", jsonArr(wx, 0.32f, wz))
                            put("rot", jsonArr(90f, 0f, 0f))
                            put("radius", 0.32)
                            put("height", 0.22)
                            put("color", "#111827")
                        })
                    }
                }
                children.put(glowNode(Triple(-1.92f, 0.6f, -0.55f), Triple(0.1f, 0.22f, 0.35f), "#FEF08A", 2.4f))
                children.put(glowNode(Triple(-1.92f, 0.6f, 0.55f), Triple(0.1f, 0.22f, 0.35f), "#FEF08A", 2.4f))
            }
            "tree_acacia" -> {
                children.put(JSONObject().apply {
                    put("type", "cylinder")
                    put("pos", jsonArr(0f, 1.4f, 0f))
                    put("radius", 0.26)
                    put("height", 2.8)
                    put("color", a)
                })
                children.put(JSONObject().apply {
                    put("type", "sphere")
                    put("pos", jsonArr(0f, 3.6f, 0f))
                    put("radius", 1.75)
                    put("height", 2.4)
                    put("color", p)
                    put("solid", false)
                })
            }
            "street_lamp" -> {
                children.put(JSONObject().apply {
                    put("type", "cylinder")
                    put("pos", jsonArr(0f, 2.2f, 0f))
                    put("radius", 0.11)
                    put("height", 4.4)
                    put("color", a)
                })
                children.put(glowNode(Triple(0f, 4.45f, 0f), Triple(0.45f, 0.26f, 0.45f), p, 2.8f))
                children.put(lightNode(Triple(0f, 4.2f, 0f), p, 1.9f, 14f))
            }
            "bench_seat" -> {
                children.put(seatNode(Triple(0f, 0.26f, 0f), Triple(2.0f, 0.44f, 0.68f), p))
                children.put(boxNode(Triple(0f, 0.66f, -0.28f), Triple(2.0f, 0.45f, 0.12f), a))
            }
            "neon_sign" -> {
                children.put(boxNode(Triple(0f, 1.2f, 0f), Triple(0.14f, 2.4f, 0.14f), a))
                children.put(labelNode(Triple(0f, 2.6f, 0.1f), item.customText.ifBlank { "TERRA" }, 68, p))
            }
            "glb_prop" -> {
                children.put(JSONObject().apply {
                    put("type", "glb")
                    put("file", item.glbFile.ifBlank { "model.glb" })
                    put("pos", jsonArr(0f, 0f, 0f))
                    put("solid", true)
                })
            }
        }

        return JSONObject().apply {
            put("type", "group")
            put("pos", jsonArr(item.x, item.y, item.z))
            put("rot", jsonArr(0f, item.rotY, 0f))
            put("scale", jsonArr(item.scale, item.scale, item.scale))
            put("children", children)
        }
    }

    private fun boxNode(
        pos: Triple<Float, Float, Float>,
        size: Triple<Float, Float, Float>,
        color: String,
        metallic: Float = 0f,
        roughness: Float = 0.8f
    ) = JSONObject().apply {
        put("type", "box")
        put("pos", jsonArr(pos.first, pos.second, pos.third))
        put("size", jsonArr(size.first, size.second, size.third))
        put("color", color)
        if (metallic > 0f) put("metallic", metallic.toDouble())
        put("roughness", roughness.toDouble())
    }

    private fun prismNode(
        pos: Triple<Float, Float, Float>,
        size: Triple<Float, Float, Float>,
        color: String
    ) = JSONObject().apply {
        put("type", "prism")
        put("pos", jsonArr(pos.first, pos.second, pos.third))
        put("size", jsonArr(size.first, size.second, size.third))
        put("color", color)
    }

    private fun glassNode(
        pos: Triple<Float, Float, Float>,
        size: Triple<Float, Float, Float>,
        color: String
    ) = JSONObject().apply {
        put("type", "box")
        put("pos", jsonArr(pos.first, pos.second, pos.third))
        put("size", jsonArr(size.first, size.second, size.third))
        put("color", color)
        put("alpha", 0.38)
        put("roughness", 0.12)
    }

    private fun glowNode(
        pos: Triple<Float, Float, Float>,
        size: Triple<Float, Float, Float>,
        color: String,
        energy: Float
    ) = JSONObject().apply {
        put("type", "box")
        put("pos", jsonArr(pos.first, pos.second, pos.third))
        put("size", jsonArr(size.first, size.second, size.third))
        put("color", color)
        put("emission", color)
        put("emission_energy", energy.toDouble())
    }

    private fun seatNode(
        pos: Triple<Float, Float, Float>,
        size: Triple<Float, Float, Float>,
        color: String
    ) = JSONObject().apply {
        put("type", "seat")
        put("pos", jsonArr(pos.first, pos.second, pos.third))
        put("size", jsonArr(size.first, size.second, size.third))
        put("color", color)
    }

    private fun labelNode(
        pos: Triple<Float, Float, Float>,
        text: String,
        fontSize: Int,
        color: String
    ) = JSONObject().apply {
        put("type", "label")
        put("pos", jsonArr(pos.first, pos.second, pos.third))
        put("text", text)
        put("font_size", fontSize)
        put("color", color)
    }

    private fun lightNode(
        pos: Triple<Float, Float, Float>,
        color: String,
        energy: Float,
        range: Float
    ) = JSONObject().apply {
        put("type", "light")
        put("light_type", "omni")
        put("pos", jsonArr(pos.first, pos.second, pos.third))
        put("color", color)
        put("energy", energy.toDouble())
        put("range", range.toDouble())
    }

    private fun jsonArr(a: Float, b: Float, c: Float): JSONArray {
        return JSONArray().apply {
            put(round2(a))
            put(round2(b))
            put(round2(c))
        }
    }

    private fun round2(v: Float): Double = String.format(Locale.US, "%.2f", v).toDouble()
}