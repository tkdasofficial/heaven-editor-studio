package com.heaven.editor.studio.android.engine3d.uv

import com.heaven.editor.studio.android.domain.model.UvIslandInfo
import com.heaven.editor.studio.android.domain.model.UvMapData
import com.heaven.editor.studio.android.domain.model.UvPackingSettings
import com.heaven.editor.studio.android.engine3d.EditableMesh
import kotlin.math.*

data class PackingResult(
    val uvMap: UvMapData,
    val packedIslandCount: Int,
    val coveragePercent: Float,
    val usedUdimTiles: List<Int>,
    val appliedScale: Float
)

data class TexelDensitySummary(
    val averageDensity: Float,
    val minDensity: Float,
    val maxDensity: Float,
    val varianceRatio: Float,
    val totalArea3D: Float,
    val totalAreaUv: Float,
    val textureWidth: Int,
    val textureHeight: Int
)

/**
 * Automatic & Resolution-Aware UV Packing Engine.
 *
 * Uses minimum-area orientation pre-alignment + multi-angle shelf/MaxRects 2D bin packing
 * with binary-search scale optimization inside the target UDIM tile (or multi-tile UDIM overflow),
 * honoring exact pixel padding + fractional margin, rotation/scaling allowances,
 * island scale preservation, relative 3D-to-UV proportion preservation, and overlap prevention.
 */
object UVPackingEngine {

    private data class Rect(val x: Float, val y: Float, val w: Float, val h: Float)

    private class PackItem(
        val key: String,
        val uvIndices: IntArray,
        val relU: FloatArray,
        val relV: FloatArray,
        val origW: Float,
        val origH: Float,
        val area3D: Float,
        val areaUv: Float,
        var bestAngleRad: Float = 0f,
        var rotW: Float = origW,
        var rotH: Float = origH,
        var placedX: Float = 0f,
        var placedY: Float = 0f,
        var placedTile: Int = 1001,
        var rotated90: Boolean = false
    )

    fun packIslands(
        mesh: EditableMesh,
        uvMap: UvMapData,
        settings: UvPackingSettings = UvPackingSettings(),
        selectedIslandIds: Set<String> = emptySet()
    ): PackingResult {
        val ensured = if (uvMap.islands.isEmpty() && uvMap.uvVertexCount > 0) {
            UVIslandManager.rebuildIslands(mesh, uvMap)
        } else uvMap

        val targetIslands = if (settings.packSelectedOnly && selectedIslandIds.isNotEmpty()) {
            ensured.islands.filter { it.id in selectedIslandIds }
        } else {
            ensured.islands
        }
        if (targetIslands.isEmpty()) {
            return PackingResult(ensured, 0, 0f, listOf(settings.targetUdimTile), 1f)
        }

        val res = settings.textureResolution.coerceIn(64, 8192)
        val pxPad = settings.pixelPadding.coerceAtLeast(0).toFloat() / res.toFloat()
        val effectiveMargin = max(settings.islandMargin.coerceIn(0f, 0.15f), pxPad)

        val coords = ensured.uvCoords.copyOf()
        val items = buildPackItems(coords, targetIslands, settings)

        // Binary search the largest global uniform scale factor that fits in [margin, 1-margin]^2
        val tileBase = settings.targetUdimTile.coerceAtLeast(1001)
        val usedTiles = LinkedHashSet<Int>()
        val appliedScale: Float

        if (settings.preserveIslandScale || !settings.allowScaling) {
            appliedScale = 1f
            placeItemsMultiTile(items, 1f, effectiveMargin, settings.allowRotation, tileBase, settings.allowMultiTileOverflow, usedTiles)
        } else {
            val totalItemArea = items.sumOf { (it.rotW * it.rotH).toDouble() }.coerceAtLeast(1e-8)
            val usableArea = (1.0 - effectiveMargin * 2.0).coerceAtLeast(0.1).let { it * it }
            val upperEst = sqrt(usableArea / totalItemArea).toFloat() * 1.45f
            var lo = 0.0005f
            var hi = upperEst.coerceIn(0.01f, 500f)
            // Expand hi briefly if even upperEst fits
            if (tryPackSingleTile(items, hi, effectiveMargin, settings.allowRotation)) {
                var guard = 0
                while (tryPackSingleTile(items, hi, effectiveMargin, settings.allowRotation) && guard++ < 8) {
                    lo = hi
                    hi *= 1.5f
                }
            }
            var best = lo
            repeat(18) {
                val mid = (lo + hi) * 0.5f
                if (tryPackSingleTile(items, mid, effectiveMargin, settings.allowRotation)) {
                    best = mid
                    lo = mid
                } else {
                    hi = mid
                }
            }
            // Final tiny safety inset (0.992f) guarantees zero touching/floating-point overlap
            appliedScale = best * 0.992f
            val ok = tryPackSingleTile(items, appliedScale, effectiveMargin, settings.allowRotation)
            if (ok) {
                for (it in items) it.placedTile = tileBase
                usedTiles.add(tileBase)
            } else {
                placeItemsMultiTile(items, appliedScale, effectiveMargin, settings.allowRotation, tileBase, true, usedTiles)
            }
        }

        // Write packed coordinates back into coords buffer
        for (item in items) {
            val tIdx = (item.placedTile - 1001).coerceAtLeast(0)
            val tileOffU = (tIdx % 10).toFloat()
            val tileOffV = (tIdx / 10).toFloat()
            val angle = item.bestAngleRad + if (item.rotated90) (PI * 0.5).toFloat() else 0f
            val c = cos(angle); val s = sin(angle)
            var minU = Float.POSITIVE_INFINITY; var minV = Float.POSITIVE_INFINITY
            val tmpU = FloatArray(item.uvIndices.size)
            val tmpV = FloatArray(item.uvIndices.size)
            for (k in item.uvIndices.indices) {
                val ru = (item.relU[k] * c - item.relV[k] * s) * appliedScale
                val rv = (item.relU[k] * s + item.relV[k] * c) * appliedScale
                tmpU[k] = ru; tmpV[k] = rv
                if (ru < minU) minU = ru
                if (rv < minV) minV = rv
            }
            for (k in item.uvIndices.indices) {
                val ui = item.uvIndices[k]
                coords[ui * 2] = tileOffU + item.placedX + (tmpU[k] - minU)
                coords[ui * 2 + 1] = tileOffV + item.placedY + (tmpV[k] - minV)
            }
        }

        val rebuilt = UVIslandManager.rebuildIslands(
            mesh,
            ensured.copy(
                uvCoords = coords,
                textureWidth = res,
                textureHeight = res,
                revision = ensured.revision + 1
            )
        )
        val totalUvArea = rebuilt.islands.sumOf { it.areaUv.toDouble() }.toFloat()
        val tileCount = usedTiles.size.coerceAtLeast(1)
        val coverage = ((totalUvArea / tileCount) * 100f).coerceIn(0f, 100f)
        return PackingResult(
            uvMap = rebuilt,
            packedIslandCount = targetIslands.size,
            coveragePercent = coverage,
            usedUdimTiles = usedTiles.toList().ifEmpty { listOf(tileBase) },
            appliedScale = appliedScale
        )
    }

    /**
     * Packs UV islands across MULTIPLE independent objects into a shared [0, 1]^2 atlas
     * WITHOUT merging the 3D objects or their geometry!
     */
    fun packSharedAtlas(
        entries: List<Triple<String, EditableMesh, UvMapData>>,
        settings: UvPackingSettings = UvPackingSettings()
    ): Map<String, UvMapData> {
        if (entries.isEmpty()) return emptyMap()
        val res = settings.textureResolution.coerceIn(64, 8192)
        val pxPad = settings.pixelPadding.coerceAtLeast(0).toFloat() / res.toFloat()
        val effectiveMargin = max(settings.islandMargin.coerceIn(0f, 0.15f), pxPad)

        val rebuiltMaps = HashMap<String, UvMapData>(entries.size)
        val coordBufs = HashMap<String, FloatArray>(entries.size)
        val itemToObj = HashMap<String, String>()
        val allItems = ArrayList<PackItem>()

        for ((objId, mesh, map) in entries) {
            val ensured = UVIslandManager.rebuildIslands(mesh, map)
            rebuiltMaps[objId] = ensured
            val c = ensured.uvCoords.copyOf()
            coordBufs[objId] = c
            val items = buildPackItems(c, ensured.islands, settings, keyPrefix = "${objId}::")
            for (it in items) {
                itemToObj[it.key] = objId
                allItems.add(it)
            }
        }
        if (allItems.isEmpty()) return rebuiltMaps

        val tileBase = settings.targetUdimTile.coerceAtLeast(1001)
        val usedTiles = LinkedHashSet<Int>()
        val totalItemArea = allItems.sumOf { (it.rotW * it.rotH).toDouble() }.coerceAtLeast(1e-8)
        val usableArea = (1.0 - effectiveMargin * 2.0).coerceAtLeast(0.1).let { it * it }
        var lo = 0.0005f
        var hi = (sqrt(usableArea / totalItemArea).toFloat() * 1.4f).coerceIn(0.01f, 500f)
        var best = lo
        repeat(18) {
            val mid = (lo + hi) * 0.5f
            if (tryPackSingleTile(allItems, mid, effectiveMargin, settings.allowRotation)) {
                best = mid; lo = mid
            } else {
                hi = mid
            }
        }
        val appliedScale = best * 0.992f
        if (tryPackSingleTile(allItems, appliedScale, effectiveMargin, settings.allowRotation)) {
            for (it in allItems) it.placedTile = tileBase
        } else {
            placeItemsMultiTile(allItems, appliedScale, effectiveMargin, settings.allowRotation, tileBase, true, usedTiles)
        }

        for (item in allItems) {
            val objId = itemToObj[item.key] ?: continue
            val coords = coordBufs[objId] ?: continue
            val tIdx = (item.placedTile - 1001).coerceAtLeast(0)
            val tileOffU = (tIdx % 10).toFloat()
            val tileOffV = (tIdx / 10).toFloat()
            val angle = item.bestAngleRad + if (item.rotated90) (PI * 0.5).toFloat() else 0f
            val c = cos(angle); val s = sin(angle)
            var minU = Float.POSITIVE_INFINITY; var minV = Float.POSITIVE_INFINITY
            val tmpU = FloatArray(item.uvIndices.size)
            val tmpV = FloatArray(item.uvIndices.size)
            for (k in item.uvIndices.indices) {
                val ru = (item.relU[k] * c - item.relV[k] * s) * appliedScale
                val rv = (item.relU[k] * s + item.relV[k] * c) * appliedScale
                tmpU[k] = ru; tmpV[k] = rv
                if (ru < minU) minU = ru
                if (rv < minV) minV = rv
            }
            for (k in item.uvIndices.indices) {
                val ui = item.uvIndices[k]
                coords[ui * 2] = tileOffU + item.placedX + (tmpU[k] - minU)
                coords[ui * 2 + 1] = tileOffV + item.placedY + (tmpV[k] - minV)
            }
        }

        val out = LinkedHashMap<String, UvMapData>(entries.size)
        for ((objId, mesh, _) in entries) {
            val prev = rebuiltMaps[objId]!!
            out[objId] = UVIslandManager.rebuildIslands(
                mesh,
                prev.copy(
                    uvCoords = coordBufs[objId]!!,
                    textureWidth = res,
                    textureHeight = res,
                    revision = prev.revision + 1
                )
            )
        }
        return out
    }

    private fun buildPackItems(
        coords: FloatArray,
        islands: List<UvIslandInfo>,
        settings: UvPackingSettings,
        keyPrefix: String = ""
    ): List<PackItem> {
        val rotSteps = if (settings.allowRotation) settings.efficiency.rotationSteps else 1
        // Compute reference density ratio when preserving relative 3D proportions
        val total3D = islands.sumOf { it.area3D.toDouble() }.coerceAtLeast(1e-8)
        val totalUv = islands.sumOf { it.areaUv.toDouble() }.coerceAtLeast(1e-8)
        val avgRatio = sqrt(totalUv / total3D).toFloat()

        return islands.map { isl ->
            val n = isl.uvVertexIndices.size
            val relU = FloatArray(n)
            val relV = FloatArray(n)
            val cu = isl.centerU; val cv = isl.centerV
            val propScale = if (settings.preserveRelativeProportions && !settings.preserveIslandScale &&
                isl.area3D > 1e-7f && isl.areaUv > 1e-9f
            ) {
                val curRatio = sqrt(isl.areaUv / isl.area3D)
                (avgRatio / curRatio.coerceAtLeast(1e-5f)).coerceIn(0.15f, 8f)
            } else 1f

            for (k in 0 until n) {
                val ui = isl.uvVertexIndices[k]
                relU[k] = (coords[ui * 2] - cu) * propScale
                relV[k] = (coords[ui * 2 + 1] - cv) * propScale
            }

            var bestAngle = 0f
            var bestArea = Float.POSITIVE_INFINITY
            var bestW = (isl.width * propScale).coerceAtLeast(1e-4f)
            var bestH = (isl.height * propScale).coerceAtLeast(1e-4f)

            val stepCount = if (rotSteps <= 1) 1 else rotSteps
            for (sIdx in 0 until stepCount) {
                val ang = if (stepCount == 1) 0f else (sIdx * (PI.toFloat() * 0.5f) / stepCount)
                val ca = cos(ang); val sa = sin(ang)
                var mnU = Float.POSITIVE_INFINITY; var mxU = Float.NEGATIVE_INFINITY
                var mnV = Float.POSITIVE_INFINITY; var mxV = Float.NEGATIVE_INFINITY
                for (k in 0 until n) {
                    val ru = relU[k] * ca - relV[k] * sa
                    val rv = relU[k] * sa + relV[k] * ca
                    if (ru < mnU) mnU = ru; if (ru > mxU) mxU = ru
                    if (rv < mnV) mnV = rv; if (rv > mxV) mxV = rv
                }
                val w = (mxU - mnU).coerceAtLeast(1e-4f)
                val h = (mxV - mnV).coerceAtLeast(1e-4f)
                val a = w * h
                if (a < bestArea) {
                    bestArea = a; bestAngle = ang; bestW = w; bestH = h
                }
            }

            PackItem(
                key = "$keyPrefix${isl.id}",
                uvIndices = isl.uvVertexIndices,
                relU = relU,
                relV = relV,
                origW = bestW,
                origH = bestH,
                area3D = isl.area3D,
                areaUv = isl.areaUv,
                bestAngleRad = bestAngle,
                rotW = bestW,
                rotH = bestH
            )
        }.sortedByDescending { max(it.rotW, it.rotH) * 0.65f + (it.rotW * it.rotH) * 0.35f }
    }

    /**
     * MaxRects Best-Short-Side-Fit single-tile 2D packer inside `[margin, 1 - margin]^2`.
     */
    private fun tryPackSingleTile(
        items: List<PackItem>,
        scale: Float,
        margin: Float,
        allowRotation: Boolean
    ): Boolean {
        val usable = 1f - margin
        if (usable <= margin) return false
        val freeRects = ArrayList<Rect>(items.size * 2 + 4)
        freeRects.add(Rect(margin, margin, (1f - margin * 2f).coerceAtLeast(1e-5f), (1f - margin * 2f).coerceAtLeast(1e-5f)))

        for (item in items) {
            val rw = item.rotW * scale
            val rh = item.rotH * scale
            val needW = rw + margin
            val needH = rh + margin

            var bestIdx = -1
            var bestShort = Float.POSITIVE_INFINITY
            var bestLong = Float.POSITIVE_INFINITY
            var bestRot = false

            for (i in freeRects.indices) {
                val fr = freeRects[i]
                // Normal orientation (last margin edge only requires rw, rh inside inner box)
                if (rw <= fr.w + 1e-6f && rh <= fr.h + 1e-6f) {
                    val leftX = fr.w - rw
                    val leftY = fr.h - rh
                    val s = min(leftX, leftY)
                    val l = max(leftX, leftY)
                    if (s < bestShort || (s == bestShort && l < bestLong)) {
                        bestShort = s; bestLong = l; bestIdx = i; bestRot = false
                    }
                }
                if (allowRotation && rh <= fr.w + 1e-6f && rw <= fr.h + 1e-6f) {
                    val leftX = fr.w - rh
                    val leftY = fr.h - rw
                    val s = min(leftX, leftY)
                    val l = max(leftX, leftY)
                    if (s < bestShort || (s == bestShort && l < bestLong)) {
                        bestShort = s; bestLong = l; bestIdx = i; bestRot = true
                    }
                }
            }
            if (bestIdx < 0) return false

            val fr = freeRects[bestIdx]
            item.placedX = fr.x
            item.placedY = fr.y
            item.rotated90 = bestRot
            val usedW = if (bestRot) needH else needW
            val usedH = if (bestRot) needW else needH
            val placed = Rect(fr.x, fr.y, usedW, usedH)

            // Split overlapping free rects (MaxRects guillotine split + prune)
            var i = 0
            var size = freeRects.size
            while (i < size) {
                val r = freeRects[i]
                if (rectsOverlap(r, placed)) {
                    freeRects.removeAt(i)
                    size--
                    if (placed.x > r.x) {
                        freeRects.add(Rect(r.x, r.y, placed.x - r.x, r.h))
                    }
                    if (placed.x + placed.w < r.x + r.w) {
                        val nx = placed.x + placed.w
                        freeRects.add(Rect(nx, r.y, (r.x + r.w) - nx, r.h))
                    }
                    if (placed.y > r.y) {
                        freeRects.add(Rect(r.x, r.y, r.w, placed.y - r.y))
                    }
                    if (placed.y + placed.h < r.y + r.h) {
                        val ny = placed.y + placed.h
                        freeRects.add(Rect(r.x, ny, r.w, (r.y + r.h) - ny))
                    }
                } else {
                    i++
                }
            }
            pruneContainedRects(freeRects)
        }
        return true
    }

    private fun placeItemsMultiTile(
        items: List<PackItem>,
        scale: Float,
        margin: Float,
        allowRotation: Boolean,
        startTile: Int,
        allowOverflow: Boolean,
        usedTiles: MutableSet<Int>
    ) {
        val remaining = ArrayList(items)
        var tile = startTile
        var tileGuard = 0
        while (remaining.isNotEmpty() && tileGuard++ < 32) {
            val batch = ArrayList<PackItem>()
            val nextRem = ArrayList<PackItem>()
            val freeRects = ArrayList<Rect>()
            freeRects.add(Rect(margin, margin, (1f - margin * 2f).coerceAtLeast(0.05f), (1f - margin * 2f).coerceAtLeast(0.05f)))
            for (item in remaining) {
                val rw = item.rotW * scale
                val rh = item.rotH * scale
                var placedOk = false
                for (i in freeRects.indices) {
                    val fr = freeRects[i]
                    val fitsN = rw <= fr.w + 1e-5f && rh <= fr.h + 1e-5f
                    val fitsR = allowRotation && rh <= fr.w + 1e-5f && rw <= fr.h + 1e-5f
                    if (fitsN || fitsR) {
                        val rot = !fitsN && fitsR
                        item.placedX = fr.x; item.placedY = fr.y; item.rotated90 = rot; item.placedTile = tile
                        val used = Rect(fr.x, fr.y, (if (rot) rh else rw) + margin, (if (rot) rw else rh) + margin)
                        freeRects.removeAt(i)
                        if (used.x + used.w < fr.x + fr.w) freeRects.add(Rect(used.x + used.w, fr.y, (fr.x + fr.w) - (used.x + used.w), fr.h))
                        if (used.y + used.h < fr.y + fr.h) freeRects.add(Rect(fr.x, used.y + used.h, fr.w, (fr.y + fr.h) - (used.y + used.h)))
                        placedOk = true
                        batch.add(item)
                        break
                    }
                }
                if (!placedOk) {
                    if (!allowOverflow || batch.isEmpty()) {
                        // Place anyway at origin of current tile so loop always terminates
                        item.placedX = margin; item.placedY = margin; item.rotated90 = false; item.placedTile = tile
                        batch.add(item)
                    } else {
                        nextRem.add(item)
                    }
                }
            }
            usedTiles.add(tile)
            remaining.clear()
            remaining.addAll(nextRem)
            tile++
        }
    }

    private fun rectsOverlap(a: Rect, b: Rect): Boolean =
        a.x < b.x + b.w - 1e-6f && a.x + a.w > b.x + 1e-6f &&
            a.y < b.y + b.h - 1e-6f && a.y + a.h > b.y + 1e-6f

    private fun pruneContainedRects(rects: MutableList<Rect>) {
        if (rects.size > 128) {
            rects.sortByDescending { it.w * it.h }
            rects.subList(96, rects.size).clear()
        }
        var i = 0
        while (i < rects.size) {
            var j = i + 1
            var removedI = false
            while (j < rects.size) {
                val a = rects[i]; val b = rects[j]
                if (a.x >= b.x - 1e-6f && a.y >= b.y - 1e-6f &&
                    a.x + a.w <= b.x + b.w + 1e-6f && a.y + a.h <= b.y + b.h + 1e-6f
                ) {
                    rects.removeAt(i)
                    removedI = true
                    break
                }
                if (b.x >= a.x - 1e-6f && b.y >= a.y - 1e-6f &&
                    b.x + b.w <= a.x + a.w + 1e-6f && b.y + b.h <= a.y + a.h + 1e-6f
                ) {
                    rects.removeAt(j)
                } else {
                    j++
                }
            }
            if (!removedI) i++
        }
    }
}

/**
 * Texel Density Manager (px / meter at the UV map's target texture resolution).
 */
object TexelDensityManager {

    fun calculateSummary(mesh: EditableMesh, uvMap: UvMapData): TexelDensitySummary {
        val ensured = if (uvMap.islands.isEmpty() && uvMap.uvVertexCount > 0) {
            UVIslandManager.rebuildIslands(mesh, uvMap)
        } else uvMap

        var total3D = 0.0
        var totalUv = 0.0
        var minD = Float.POSITIVE_INFINITY
        var maxD = 0f

        for (isl in ensured.islands) {
            total3D += isl.area3D
            totalUv += isl.areaUv
            if (isl.area3D > 1e-6f && isl.texelDensity > 0f) {
                if (isl.texelDensity < minD) minD = isl.texelDensity
                if (isl.texelDensity > maxD) maxD = isl.texelDensity
            }
        }
        val pxArea = ensured.textureWidth.toDouble().coerceAtLeast(1.0) * ensured.textureHeight.toDouble().coerceAtLeast(1.0)
        val avg = if (total3D > 1e-8 && totalUv > 1e-10) {
            (sqrt(totalUv * pxArea) / sqrt(total3D)).toFloat()
        } else 0f
        if (!minD.isFinite()) minD = avg
        val variance = if (minD > 1e-4f) (maxD / minD) else if (maxD > 0f) 99f else 1f

        return TexelDensitySummary(
            averageDensity = avg,
            minDensity = minD,
            maxDensity = maxD,
            varianceRatio = variance,
            totalArea3D = total3D.toFloat(),
            totalAreaUv = totalUv.toFloat(),
            textureWidth = ensured.textureWidth,
            textureHeight = ensured.textureHeight
        )
    }

    /**
     * Scales each selected island (or all islands if empty) around its centroid so its texel
     * density equals [targetPxPerMeter]. If [preserveRelativeScale] is true, applies one uniform
     * group factor so the average hits the target while keeping relative island sizes intact.
     */
    fun applyTargetDensity(
        mesh: EditableMesh,
        uvMap: UvMapData,
        targetPxPerMeter: Float,
        selectedIslandIds: Set<String> = emptySet(),
        preserveRelativeScale: Boolean = false
    ): UvMapData {
        val target = targetPxPerMeter.coerceIn(1f, 32768f)
        val ensured = UVIslandManager.rebuildIslands(mesh, uvMap)
        val islands = if (selectedIslandIds.isNotEmpty()) {
            ensured.islands.filter { it.id in selectedIslandIds }
        } else ensured.islands
        if (islands.isEmpty()) return ensured

        val coords = ensured.uvCoords.copyOf()
        if (preserveRelativeScale) {
            val sum3D = islands.sumOf { it.area3D.toDouble() }.coerceAtLeast(1e-8)
            val sumUv = islands.sumOf { it.areaUv.toDouble() }.coerceAtLeast(1e-10)
            val pxArea = ensured.textureWidth.toDouble() * ensured.textureHeight.toDouble()
            val curAvg = (sqrt(sumUv * pxArea) / sqrt(sum3D)).toFloat().coerceAtLeast(1e-4f)
            val factor = (target / curAvg).coerceIn(0.02f, 50f)
            var cu = 0f; var cv = 0f; var count = 0
            for (isl in islands) {
                for (ui in isl.uvVertexIndices) {
                    cu += coords[ui * 2]; cv += coords[ui * 2 + 1]; count++
                }
            }
            if (count > 0) {
                cu /= count; cv /= count
                for (isl in islands) {
                    for (ui in isl.uvVertexIndices) {
                        coords[ui * 2] = cu + (coords[ui * 2] - cu) * factor
                        coords[ui * 2 + 1] = cv + (coords[ui * 2 + 1] - cv) * factor
                    }
                }
            }
        } else {
            for (isl in islands) {
                if (isl.texelDensity <= 1e-4f || isl.area3D <= 1e-7f) continue
                val factor = (target / isl.texelDensity).coerceIn(0.02f, 50f)
                val cu = isl.centerU; val cv = isl.centerV
                for (ui in isl.uvVertexIndices) {
                    coords[ui * 2] = cu + (coords[ui * 2] - cu) * factor
                    coords[ui * 2 + 1] = cv + (coords[ui * 2 + 1] - cv) * factor
                }
            }
        }
        return UVIslandManager.rebuildIslands(mesh, ensured.copy(uvCoords = coords, revision = ensured.revision + 1))
    }

    /**
     * Matches texel density across all islands to either the active/reference island or the mesh average.
     */
    fun matchIslandsDensity(
        mesh: EditableMesh,
        uvMap: UvMapData,
        referenceIslandId: String? = null
    ): UvMapData {
        val ensured = UVIslandManager.rebuildIslands(mesh, uvMap)
        val refDensity = referenceIslandId?.let { id ->
            ensured.islands.firstOrNull { it.id == id }?.texelDensity?.takeIf { it > 1e-3f }
        } ?: calculateSummary(mesh, ensured).averageDensity
        if (refDensity <= 1e-3f) return ensured
        return applyTargetDensity(mesh, ensured, refDensity, emptySet(), preserveRelativeScale = false)
    }

    /**
     * Matches texel density across multiple independent selected objects to a shared target
     * (either explicit [explicitTargetDensity] or the weighted average across all objects).
     */
    fun matchAcrossObjects(
        entries: List<Triple<String, EditableMesh, UvMapData>>,
        explicitTargetDensity: Float? = null
    ): Map<String, UvMapData> {
        if (entries.isEmpty()) return emptyMap()
        val summaries = entries.map { (id, m, u) -> id to calculateSummary(m, u) }
        val target = explicitTargetDensity?.takeIf { it > 1f } ?: run {
            val tot3D = summaries.sumOf { it.second.totalArea3D.toDouble() }.coerceAtLeast(1e-8)
            val totUvPx = summaries.sumOf {
                it.second.totalAreaUv.toDouble() * it.second.textureWidth * it.second.textureHeight
            }.coerceAtLeast(1e-8)
            (sqrt(totUvPx) / sqrt(tot3D)).toFloat().coerceAtLeast(32f)
        }
        val out = LinkedHashMap<String, UvMapData>(entries.size)
        for ((id, mesh, map) in entries) {
            out[id] = applyTargetDensity(mesh, map, target)
        }
        return out
    }
}
