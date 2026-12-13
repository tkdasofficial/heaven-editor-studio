package com.heaven.editor.studio.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.MeshEditingEngine
import com.heaven.editor.studio.android.engine3d.ProceduralGeometryEngine
import com.heaven.editor.studio.android.engine3d.RetopologyEngine
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.ui.components.StudioOnOffToggle
import com.heaven.editor.studio.android.ui.components.StudioPrimaryButton
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DUiState
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun LeftProceduralCreatePage3D(
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var gearTeeth by remember { mutableStateOf(16) }
    var revolveSegs by remember { mutableStateOf(24) }
    var arrayCount by remember { mutableStateOf(4) }
    var arraySpacing by remember { mutableStateOf(2.2f) }
    var arrayRadial by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Parametric Mechanical & Profiles")
        Text("Gear Teeth: $gearTeeth", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(value = gearTeeth.toFloat(), onValueChange = { gearTeeth = it.toInt() }, valueRange = 8f..36f)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelActionButton3D(
                label = "Gear",
                icon = Icons.Outlined.Settings,
                onClick = {
                    val gear = ProceduralGeometryEngine.createParametricGear(teeth = gearTeeth)
                    viewModel.addProceduralMesh3D("Parametric Gear ($gearTeeth T)", gear)
                },
                modifier = Modifier.weight(1f).testTag("proc_create_gear")
            )
            PanelActionButton3D(
                label = "Hex Bolt",
                icon = Icons.Outlined.Build,
                onClick = {
                    val bolt = ProceduralGeometryEngine.createHexBolt()
                    viewModel.addProceduralMesh3D("Hex Bolt", bolt)
                },
                modifier = Modifier.weight(1f).testTag("proc_create_bolt")
            )
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Revolve, Sweep & Extrude Profiles")
        Text("Lathe Segments: $revolveSegs", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(value = revolveSegs.toFloat(), onValueChange = { revolveSegs = it.toInt() }, valueRange = 8f..48f)

        PanelActionButton3D(
            label = "Lathe / Revolve Vase",
            icon = Icons.Outlined.Cyclone,
            onClick = {
                val profile = listOf(
                    0.42f to -0.9f,
                    0.68f to -0.3f,
                    0.32f to 0.35f,
                    0.54f to 0.9f
                )
                val vase = ProceduralGeometryEngine.revolveProfile(profileRY = profile, segments = revolveSegs, angleDeg = 360f)
                viewModel.addProceduralMesh3D("Revolve Vase", vase)
            },
            modifier = Modifier.fillMaxWidth().testTag("proc_revolve_vase")
        )
        PanelActionButton3D(
            label = "Extrude Star Profile",
            icon = Icons.Outlined.StarOutline,
            onClick = {
                val star = List(10) { idx ->
                    val ang = idx * (2.0 * PI / 10.0)
                    val r = if (idx % 2 == 0) 0.95f else 0.42f
                    Pair((cos(ang) * r).toFloat(), (sin(ang) * r).toFloat())
                }
                val mesh = ProceduralGeometryEngine.extrudeProfile(star, height = 0.55f, steps = 2, taperTop = 0.9f)
                viewModel.addProceduralMesh3D("Star Extrude", mesh)
            },
            modifier = Modifier.fillMaxWidth().testTag("proc_extrude_star")
        )
        PanelActionButton3D(
            label = "Sweep Curved Pipe",
            icon = Icons.Outlined.Route,
            onClick = {
                val profile = List(10) { i ->
                    val a = i * (2.0 * PI / 10.0)
                    Pair((cos(a) * 0.22f).toFloat(), (sin(a) * 0.22f).toFloat())
                }
                val path = listOf(
                    Vec3(-1.2f, 0f, 0f),
                    Vec3(-0.4f, 0.6f, 0.3f),
                    Vec3(0.4f, 0.9f, -0.2f),
                    Vec3(1.3f, 0.3f, 0.4f)
                )
                val pipe = ProceduralGeometryEngine.sweepProfileAlongPath(
                    path = path,
                    profileRadius = 0.22f,
                    profileSides = 10,
                    capEnds = true,
                    profile2D = profile
                )
                viewModel.addProceduralMesh3D("Swept Pipe", pipe)
            },
            modifier = Modifier.fillMaxWidth().testTag("proc_sweep_pipe")
        )

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Array / Radial Repeat Selected")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab("Linear", !arrayRadial, { arrayRadial = false }, Modifier.weight(1f))
            StudioSegmentedTab("Radial", arrayRadial, { arrayRadial = true }, Modifier.weight(1f))
        }
        Text("Count: $arrayCount · Offset: ${String.format(Locale.US, "%.1fm", arraySpacing)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(value = arrayCount.toFloat(), onValueChange = { arrayCount = it.toInt() }, valueRange = 2f..12f)
        Slider(value = arraySpacing, onValueChange = { arraySpacing = it }, valueRange = 0.5f..5.0f)

        PanelActionButton3D(
            label = if (arrayRadial) "Apply Radial Array" else "Apply Linear Array",
            icon = Icons.Outlined.ViewModule,
            onClick = {
                val sel = primarySelected ?: return@PanelActionButton3D
                if (sel.kind != ObjectKind3D.MESH) return@PanelActionButton3D
                val srcMesh = EditableMesh.fromSceneObject(sel)
                val arrayed = ProceduralGeometryEngine.duplicateArray(
                    source = srcMesh,
                    count = arrayCount,
                    radial = arrayRadial,
                    axis = "Y",
                    spacing = arraySpacing
                )
                viewModel.updateObjectById3D(sel.id, "Applied Procedural Array x$arrayCount") { obj ->
                    obj.copy(primitiveType = null, customMesh = arrayed.toCustomMeshData("array_${obj.id}"))
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("proc_apply_array")
        )
    }
}

@Composable
internal fun LeftCurveSplinePage3D(
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Create Curve / Spline")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CurveSplineType.entries.forEach { st ->
                PanelActionButton3D(
                    label = st.label,
                    onClick = { viewModel.createCurveObject3D(st) },
                    modifier = Modifier.weight(1f).testTag("create_curve_${st.name.lowercase()}")
                )
            }
        }

        val curveData = primarySelected?.curveData
        if (primarySelected?.kind != ObjectKind3D.CURVE || curveData == null) {
            Text(
                "Select a Curve object.",
                style = MaterialTheme.typography.bodySmall,
                color = sc.textSecondary
            )
            return
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Spline Type (${curveData.points.size} pts)")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CurveSplineType.entries.forEach { st ->
                StudioSegmentedTab(
                    label = st.label,
                    selected = curveData.splineType == st,
                    onClick = { viewModel.updateSelectedCurve3D("Spline -> ${st.label}") { it.copy(splineType = st) } },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        StudioOnOffToggle(
            label = "Closed Loop",
            checked = curveData.closed,
            onCheckedChange = { on -> viewModel.updateSelectedCurve3D("Toggled closed spline") { it.copy(closed = on) } }
        )

        Text("Bevel Radius: ${String.format(Locale.US, "%.2fm", curveData.bevelRadius)}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
        Slider(
            value = curveData.bevelRadius.coerceIn(0f, 0.5f),
            onValueChange = { r -> viewModel.updateSelectedCurve3D("Curve Bevel") { it.copy(bevelRadius = r) } },
            valueRange = 0f..0.5f
        )

        Text("Extrude Depth: ${String.format(Locale.US, "%.2fm", curveData.extrudeDepth)}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
        Slider(
            value = curveData.extrudeDepth.coerceIn(0f, 1.5f),
            onValueChange = { d -> viewModel.updateSelectedCurve3D("Curve Extrude") { it.copy(extrudeDepth = d) } },
            valueRange = 0f..1.5f
        )

        Text("Subdivision Resolution: ${curveData.resolution}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
        Slider(
            value = curveData.resolution.toFloat().coerceIn(4f, 32f),
            onValueChange = { res -> viewModel.updateSelectedCurve3D("Curve Resolution") { it.copy(resolution = res.toInt()) } },
            valueRange = 4f..32f
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelActionButton3D(
                label = "+ Point",
                icon = Icons.Outlined.Add,
                onClick = {
                    viewModel.updateSelectedCurve3D("Added curve point") {
                        com.heaven.editor.studio.android.engine3d.CurveSplineEngine.appendControlPoint(it)
                    }
                },
                modifier = Modifier.weight(1f).testTag("curve_add_point")
            )
            PanelActionButton3D(
                label = "Subdivide",
                icon = Icons.Outlined.GridOn,
                onClick = {
                    viewModel.updateSelectedCurve3D("Subdivided spline") {
                        com.heaven.editor.studio.android.engine3d.CurveSplineEngine.subdivideCurve(it)
                    }
                },
                modifier = Modifier.weight(1f).testTag("curve_subdivide")
            )
        }

        StudioPrimaryButton(
            label = "Convert to Editable Mesh",
            icon = Icons.Outlined.Transform,
            onClick = { viewModel.convertSelectedCurveToMesh3D() },
            testTag = "curve_convert_to_mesh",
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun LeftCharacterStudioPage3D(
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var scale by remember { mutableStateOf(1.0f) }
    var includeFingers by remember { mutableStateOf(true) }
    var includeClothing by remember { mutableStateOf(true) }
    var includeHair by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Human Character")

        Text("Height Scale: ${String.format(Locale.US, "%.2fx", scale)}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
        Slider(value = scale, onValueChange = { scale = it }, valueRange = 0.5f..2.0f)

        StudioOnOffToggle(
            label = "Detailed Fingers (10)",
            checked = includeFingers,
            onCheckedChange = { includeFingers = it }
        )
        StudioOnOffToggle(
            label = "Clothing & Jacket",
            checked = includeClothing,
            onCheckedChange = { includeClothing = it }
        )
        StudioOnOffToggle(
            label = "Sculpted Hair Cap",
            checked = includeHair,
            onCheckedChange = { includeHair = it }
        )

        Spacer(Modifier.height(4.dp))
        StudioPrimaryButton(
            label = "Create Human Character",
            icon = Icons.Outlined.AccessibilityNew,
            onClick = { viewModel.addHumanCharacter3D(scale, includeFingers, includeClothing, includeHair) },
            testTag = "spawn_human_character",
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun LeftVehicleStudioPage3D(
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var scale by remember { mutableStateOf(1.0f) }
    var includeInterior by remember { mutableStateOf(true) }
    var paintColor by remember { mutableStateOf(0xFFDC2626L) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Sports Hypercar")

        StudioSectionLabel("Paint Finish")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0xFFDC2626L, 0xFF2563EBL, 0xFFF59E0BL, 0xFFE5E7EBL, 0xFF10B981L, 0xFF334155L).forEach { argb ->
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(if (paintColor == argb) 2.5.dp else 1.dp, if (paintColor == argb) sc.activeFill else sc.hairlineBorder, CircleShape)
                        .clickable { paintColor = argb }
                )
            }
        }

        Text("Scale: ${String.format(Locale.US, "%.2fx", scale)}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
        Slider(value = scale, onValueChange = { scale = it }, valueRange = 0.5f..2.0f)

        StudioOnOffToggle(
            label = "Cockpit Interior (Seats/Wheel)",
            checked = includeInterior,
            onCheckedChange = { includeInterior = it }
        )

        StudioPrimaryButton(
            label = "Create Sports Hypercar",
            icon = Icons.Outlined.DirectionsCar,
            onClick = { viewModel.addHypercarVehicle3D(scale, includeInterior, paintColor) },
            testTag = "spawn_sports_hypercar",
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun LeftEnvironmentStudioPage3D(
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var treeHeight by remember { mutableStateOf(4.2f) }
    var branches by remember { mutableStateOf(5) }
    var terrainRes by remember { mutableStateOf(20) }
    var terrainAmp by remember { mutableStateOf(2.0f) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Foliage & Trees")
        Text("Height: ${String.format(Locale.US, "%.1fm", treeHeight)} · Branches: $branches", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(value = treeHeight, onValueChange = { treeHeight = it }, valueRange = 2.0f..10.0f)
        Slider(value = branches.toFloat(), onValueChange = { branches = it.toInt() }, valueRange = 2f..8f)
        PanelActionButton3D(
            label = "Add Procedural Tree",
            icon = Icons.Outlined.Park,
            onClick = { viewModel.addProceduralTree3D(treeHeight, branches) },
            modifier = Modifier.fillMaxWidth().testTag("env_add_tree")
        )

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Rocks & Terrain")
        PanelActionButton3D(
            label = "Add Rock / Boulder",
            icon = Icons.Outlined.Landscape,
            onClick = { viewModel.addProceduralRock3D(radius = 1.0f) },
            modifier = Modifier.fillMaxWidth().testTag("env_add_rock")
        )
        Text("Terrain Grid: ${terrainRes}×${terrainRes} · Relief: ${String.format(Locale.US, "%.1fm", terrainAmp)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(value = terrainRes.toFloat(), onValueChange = { terrainRes = it.toInt() }, valueRange = 8f..36f)
        Slider(value = terrainAmp, onValueChange = { terrainAmp = it }, valueRange = 0.2f..5.0f)
        PanelActionButton3D(
            label = "Generate Terrain Mesh",
            icon = Icons.Outlined.Terrain,
            onClick = { viewModel.addProceduralTerrain3D(width = 18f, resolution = terrainRes, amplitude = terrainAmp) },
            modifier = Modifier.fillMaxWidth().testTag("env_add_terrain")
        )
        PanelActionButton3D(
            label = "Scatter Rock Cluster (x5)",
            icon = Icons.Outlined.Grain,
            onClick = {
                val baseRock = com.heaven.editor.studio.android.engine3d.DomainAssetGenerators.generateProceduralRockMesh(radius = 0.65f, seed = 21)
                val scattered = ProceduralGeometryEngine.duplicateArray(baseRock, count = 5, radial = true, axis = "Y", spacing = 2.4f)
                viewModel.addProceduralMesh3D("Scattered Rock Cluster", scattered)
            },
            modifier = Modifier.fillMaxWidth().testTag("env_scatter_rocks")
        )
    }
}

@Composable
internal fun LeftBooleanHardSurfacePage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val candidates = remember(scene.objects, primarySelected?.id) {
        scene.objects.filter { it.kind == ObjectKind3D.MESH && it.id != primarySelected?.id }
    }
    var targetId by remember(primarySelected?.id, candidates.size) {
        mutableStateOf(candidates.firstOrNull()?.id)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (primarySelected == null || primarySelected.kind != ObjectKind3D.MESH) {
            Text("Select a target mesh object first.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
            return
        }

        StudioSectionLabel("Boolean CSG (${primarySelected.name})")
        if (candidates.isEmpty()) {
            Text("Add a second mesh object to cut, union, or intersect.", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        } else {
            Text("Operand Mesh:", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            candidates.take(6).forEach { cand ->
                StudioSegmentedTab(
                    label = cand.name,
                    selected = targetId == cand.id,
                    onClick = { targetId = cand.id },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                BooleanOperation.entries.forEach { op ->
                    PanelActionButton3D(
                        label = op.label,
                        onClick = { targetId?.let { tid -> viewModel.executeBooleanAction3D(tid, op) } },
                        modifier = Modifier.weight(1f).testTag("bool_op_${op.name.lowercase()}")
                    )
                }
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Hard-Surface Modeling Tools")
        PanelActionButton3D(
            label = "Apply Weighted Normals",
            icon = Icons.Outlined.Tune,
            onClick = { viewModel.applyWeightedNormals3D() },
            modifier = Modifier.fillMaxWidth().testTag("hs_weighted_normals")
        )
        PanelActionButton3D(
            label = "Carve Panel Cutout",
            icon = Icons.Outlined.CropSquare,
            onClick = { viewModel.addHardSurfacePanelCutout3D() },
            modifier = Modifier.fillMaxWidth().testTag("hs_panel_cutout")
        )
        PanelActionButton3D(
            label = "Place Fastener Bolts (${if (ui3D.selectedFaces.isEmpty()) "Auto" else "${ui3D.selectedFaces.size} Faces"})",
            icon = Icons.Outlined.Hardware,
            onClick = { viewModel.addHardSurfaceFasteners3D() },
            modifier = Modifier.fillMaxWidth().testTag("hs_place_bolts")
        )
    }
}

@Composable
internal fun LeftRetopologyCleanupPage3D(
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var decimateRatio by remember { mutableStateOf(0.5f) }
    var retopoRes by remember { mutableStateOf(16) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (primarySelected == null || primarySelected.kind != ObjectKind3D.MESH) {
            Text("Select a mesh to inspect topology or retopologize.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
            return
        }

        val diag = remember(primarySelected) { viewModel.inspectMeshDiagnostics3D(primarySelected) }
        if (diag != null) {
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.hairlineBorder)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Live Topology Diagnostics", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                    TelemetryRow("Verts / Edges / Faces", "${diag.vertices} / ${diag.edges} / ${diag.faces}")
                    TelemetryRow("Triangles / Quads", "${diag.triangles} / ${diag.quads}")
                    TelemetryRow(
                        "Non-Manifold Edges",
                        "${diag.nonManifoldEdges}",
                        if (diag.nonManifoldEdges == 0) sc.success else sc.warning
                    )
                    TelemetryRow(
                        "Boundary / Holes",
                        "${diag.holeBoundaryEdges}",
                        if (diag.holeBoundaryEdges == 0) sc.success else sc.textSecondary
                    )
                }
            }
        }

        Text("Retopology & Remesh Resolution: $retopoRes", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
        Slider(value = retopoRes.toFloat(), onValueChange = { retopoRes = it.toInt() }, valueRange = 8f..28f)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelActionButton3D(
                label = "Quad Retopo",
                onClick = {
                    val m = EditableMesh.fromSceneObject(primarySelected)
                    val out = RetopologyEngine.retopologizeQuadGrid(m, targetResolution = retopoRes)
                    viewModel.updateObjectById3D(primarySelected.id, "Quad Retopology (${out.faces.size}f)") {
                        it.copy(primitiveType = null, customMesh = out.toCustomMeshData("retopo_${it.id}"))
                    }
                },
                modifier = Modifier.weight(1f).testTag("retopo_quad_grid")
            )
            PanelActionButton3D(
                label = "Voxel Remesh",
                onClick = {
                    val m = EditableMesh.fromSceneObject(primarySelected)
                    val out = RetopologyEngine.voxelRemesh(m, resolution = retopoRes.coerceIn(8, 24))
                    viewModel.updateObjectById3D(primarySelected.id, "Voxel Remeshed") {
                        it.copy(primitiveType = null, customMesh = out.toCustomMeshData("remesh_${it.id}"))
                    }
                },
                modifier = Modifier.weight(1f).testTag("retopo_voxel")
            )
        }

        Text("Edge-Collapse Decimate: ${(decimateRatio * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
        Slider(value = decimateRatio, onValueChange = { decimateRatio = it }, valueRange = 0.15f..0.9f)
        PanelActionButton3D(
            label = "Decimate (${(decimateRatio * 100).toInt()}% Keep)",
            icon = Icons.Outlined.Compress,
            onClick = {
                val m = EditableMesh.fromSceneObject(primarySelected)
                val out = RetopologyEngine.decimateEdgeCollapse(m, targetRatio = decimateRatio)
                viewModel.updateObjectById3D(primarySelected.id, "Decimated to ${out.vertices.size} verts") {
                    it.copy(primitiveType = null, customMesh = out.toCustomMeshData("dec_${it.id}"))
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("retopo_decimate")
        )

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Normals & Topology Repair")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelActionButton3D(
                label = "Triangulate",
                onClick = { viewModel.triggerEditTool(EditTool3D.TRIANGULATE) },
                modifier = Modifier.weight(1f)
            )
            PanelActionButton3D(
                label = "Quadrangulate",
                onClick = { viewModel.triggerEditTool(EditTool3D.QUADRANGULATE) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelActionButton3D(
                label = "Fix Normals",
                onClick = { viewModel.triggerEditTool(EditTool3D.RECALCULATE_NORMALS) },
                modifier = Modifier.weight(1f)
            )
            PanelActionButton3D(
                label = "Cleanup Mesh",
                onClick = { viewModel.triggerEditTool(EditTool3D.CLEANUP) },
                modifier = Modifier.weight(1f)
            )
        }
        PanelActionButton3D(
            label = "Generate 3-Tier LOD Report",
            icon = Icons.Outlined.Layers,
            onClick = {
                val m = EditableMesh.fromSceneObject(primarySelected)
                val (lod0, lod1, lod2) = RetopologyEngine.generateLodVariants(m)
                val lod1Obj = primarySelected.copy(
                    id = "lod1_${primarySelected.id.take(8)}",
                    name = "${primarySelected.name}_LOD1",
                    primitiveType = null,
                    customMesh = lod1.toCustomMeshData("lod1_${primarySelected.id}"),
                    transform = primarySelected.transform.copy(locX = primarySelected.transform.locX + 2.6)
                )
                val lod2Obj = primarySelected.copy(
                    id = "lod2_${primarySelected.id.take(8)}",
                    name = "${primarySelected.name}_LOD2",
                    primitiveType = null,
                    customMesh = lod2.toCustomMeshData("lod2_${primarySelected.id}"),
                    transform = primarySelected.transform.copy(locX = primarySelected.transform.locX + 5.2)
                )
                viewModel.update3DScene("Generated LOD0(${lod0.faces.size}f)/LOD1(${lod1.faces.size}f)/LOD2(${lod2.faces.size}f)") { doc ->
                    doc.copy(objects = doc.objects + lod1Obj + lod2Obj)
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("retopo_generate_lods")
        )
    }
}
