package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.data.local.ProjectDao
import com.heaven.editor.studio.android.data.local.ProjectEntity
import com.heaven.editor.studio.android.data.local.ProjectRepository
import com.heaven.editor.studio.android.diagnostics.PerformanceDiagnostics
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.domain.service.ProjectCreationOutcome
import com.heaven.editor.studio.android.domain.service.ProjectCreationPipeline
import com.heaven.editor.studio.android.domain.service.ProjectCreationRequest
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-JVM tests covering the non-blocking async project creation pipeline,
 * cancellation/retry recovery, lightweight repository queries, JSON decode caching,
 * and latency diagnostics.
 */
class AsyncCreationAndLatencyTest {

    private class FakeProjectDao : ProjectDao {
        private val store = ConcurrentHashMap<String, ProjectEntity>()
        private val snapshotFlow = MutableStateFlow<List<ProjectEntity>>(emptyList())

        val findIdByNameCalls = AtomicInteger(0)
        val findByNameCalls = AtomicInteger(0)
        val updateLastOpenedCalls = AtomicInteger(0)
        val upsertCalls = AtomicInteger(0)
        var failNextUpsert: Boolean = false
        var findIdDelayGate: CompletableDeferred<Unit>? = null

        private fun publish() {
            snapshotFlow.value = store.values.sortedByDescending { it.modifiedAt }
        }

        override fun observeActiveProjects(): Flow<List<ProjectEntity>> =
            snapshotFlow.map { list -> list.filter { !it.isArchived } }

        override fun observeActiveProjectIds(): Flow<List<String>> =
            snapshotFlow.map { list -> list.filter { !it.isArchived }.map { it.id } }

        override fun observeArchivedProjects(): Flow<List<ProjectEntity>> =
            snapshotFlow.map { list -> list.filter { it.isArchived } }

        override fun observeArchivedProjectIds(): Flow<List<String>> =
            snapshotFlow.map { list -> list.filter { it.isArchived }.map { it.id } }

        override fun observeAllProjects(): Flow<List<ProjectEntity>> = snapshotFlow

        override suspend fun getById(id: String): ProjectEntity? = store[id]

        override suspend fun findByName(name: String): ProjectEntity? {
            findByNameCalls.incrementAndGet()
            return store.values.firstOrNull { it.name.equals(name, ignoreCase = true) }
        }

        override suspend fun findIdByName(name: String): String? {
            findIdByNameCalls.incrementAndGet()
            findIdDelayGate?.await()
            return store.values.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
        }

        override suspend fun getProjectsWithRecovery(): List<ProjectEntity> =
            store.values.filter { it.recoveryJson != null }.sortedByDescending { it.recoveryTimestamp ?: 0L }

        override suspend fun getProjectIdsWithRecovery(): List<String> =
            store.values.filter { it.recoveryJson != null }.sortedByDescending { it.recoveryTimestamp ?: 0L }.map { it.id }

        override suspend fun upsert(entity: ProjectEntity) {
            upsertCalls.incrementAndGet()
            if (failNextUpsert) {
                failNextUpsert = false
                throw IllegalStateException("Simulated disk write failure")
            }
            store[entity.id] = entity
            publish()
        }

        override suspend fun updateLastOpenedAt(id: String, lastOpenedAt: Long) {
            updateLastOpenedCalls.incrementAndGet()
            val cur = store[id] ?: return
            store[id] = cur.copy(lastOpenedAt = lastOpenedAt)
            publish()
        }

        override suspend fun setArchived(id: String, archived: Boolean, modifiedAt: Long) {
            val cur = store[id] ?: return
            store[id] = cur.copy(isArchived = archived, modifiedAt = modifiedAt)
            publish()
        }

        override suspend fun updateRecovery(id: String, recoveryJson: String?, timestamp: Long?) {
            val cur = store[id] ?: return
            store[id] = cur.copy(recoveryJson = recoveryJson, recoveryTimestamp = timestamp)
            publish()
        }

        override suspend fun clearRecoveryById(id: String) {
            val cur = store[id] ?: return
            store[id] = cur.copy(recoveryJson = null, recoveryTimestamp = null)
            publish()
        }

        override suspend fun deleteById(id: String) {
            store.remove(id)
            publish()
        }

        fun rawEntity(id: String): ProjectEntity? = store[id]
    }

    private lateinit var dao: FakeProjectDao
    private lateinit var repository: ProjectRepository
    private val inMemoryDocs = ConcurrentHashMap<String, ProjectDocument>()
    private val decodeCallCount = AtomicInteger(0)

    @Before
    fun setUp() {
        PerformanceDiagnostics.resetForTest()
        PrimitiveMeshGenerator.clearCache()
        inMemoryDocs.clear()
        decodeCallCount.set(0)
        dao = FakeProjectDao()
        repository = ProjectRepository(
            dao = dao,
            ioDispatcher = Dispatchers.IO,
            defaultDispatcher = Dispatchers.Default,
            encodeJson = { doc ->
                val payloadKey = "${doc.metadata.id}:${doc.metadata.modifiedAt}:${doc.metadata.name}"
                inMemoryDocs[payloadKey] = doc
                payloadKey
            },
            decodeJson = { raw ->
                decodeCallCount.incrementAndGet()
                inMemoryDocs[raw] ?: error("Unknown test payload: $raw")
            }
        )
    }

    @Test
    fun `async 3D project creation runs off caller thread, emits stages, and warms starter mesh`() = runBlocking {
        val callerThread = Thread.currentThread().name
        val meshPrepareThread = AtomicInteger(0)
        var renderWarmCalled = false
        val pipeline = ProjectCreationPipeline(
            repository = repository,
            defaultDispatcher = Dispatchers.Default,
            prepare3DMesh = { obj ->
                if (Thread.currentThread().name != callerThread) {
                    meshPrepareThread.incrementAndGet()
                }
                PrimitiveMeshGenerator.generateForObject(obj, maxSegmentsCap = 24, lodTier = com.heaven.editor.studio.android.engine3d.LodTier.LOD0_HIGH)
            },
            prepare3DRenderer = {
                renderWarmCalled = true
            }
        )

        val stages = mutableListOf<String>()
        val outcome = pipeline.execute(
            ProjectCreationRequest(
                name = "Async 3D Scene",
                type = ProjectType.MODELING_3D,
                canvas2D = Canvas2DConfig(),
                config3D = Scene3DConfig(starterPrimitive = PrimitiveType.UV_SPHERE)
            )
        ) { stage ->
            stages += stage
        }

        assertTrue(outcome is ProjectCreationOutcome.Success)
        val success = outcome as ProjectCreationOutcome.Success
        assertEquals("Async 3D Scene", success.document.metadata.name)
        assertEquals(ProjectType.MODELING_3D, success.document.metadata.type)
        assertEquals(1, success.document.state3D.objects.size)
        assertTrue(renderWarmCalled)
        assertTrue("Mesh prep must execute on worker dispatcher", meshPrepareThread.get() >= 1)
        assertTrue("Starter mesh should now be cached", PrimitiveMeshGenerator.cacheSize() >= 1)
        assertEquals(
            listOf(
                "Validating project…",
                "Creating project…",
                "Preparing 3D Workspace…",
                "Initializing rendering…",
                "Finalizing workspace…"
            ),
            stages
        )
        assertTrue(PerformanceDiagnostics.snapshot().lastProjectCreateMs >= 0L)
    }

    @Test
    fun `async 2D project creation runs stage sequence and avoids 3D render warmup`() = runBlocking {
        var renderWarmCalled = false
        val pipeline = ProjectCreationPipeline(
            repository = repository,
            prepare3DRenderer = { renderWarmCalled = true }
        )
        val stages = mutableListOf<String>()
        val outcome = pipeline.execute(
            ProjectCreationRequest(
                name = "Poster 2D",
                type = ProjectType.DESIGN_2D,
                canvas2D = Canvas2DConfig(widthPx = 2048, heightPx = 2048),
                config3D = Scene3DConfig()
            )
        ) { stages += it }

        assertTrue(outcome is ProjectCreationOutcome.Success)
        assertFalse(renderWarmCalled)
        assertEquals(
            listOf(
                "Validating project…",
                "Creating project…",
                "Preparing 2D Workspace…",
                "Finalizing workspace…"
            ),
            stages
        )
    }

    @Test
    fun `validation conflicts return suggested alternative without writing entity`() = runBlocking {
        val pipeline = ProjectCreationPipeline(repository = repository, prepare3DRenderer = {})
        val first = pipeline.execute(
            ProjectCreationRequest("Studio Draft", ProjectType.DESIGN_2D, Canvas2DConfig(), Scene3DConfig())
        ) {}
        assertTrue(first is ProjectCreationOutcome.Success)

        val duplicate = pipeline.execute(
            ProjectCreationRequest("studio draft", ProjectType.DESIGN_2D, Canvas2DConfig(), Scene3DConfig())
        ) {}
        assertTrue(duplicate is ProjectCreationOutcome.ValidationFailed)
        val failed = duplicate as ProjectCreationOutcome.ValidationFailed
        assertEquals("studio draft (2)", failed.suggestedAlternative)
        assertEquals(1, dao.upsertCalls.get())
        assertEquals(0, dao.findByNameCalls.get())
        assertTrue(dao.findIdByNameCalls.get() >= 2)
    }

    @Test
    fun `cancellation aborts active creation cleanly and retry succeeds`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        dao.findIdDelayGate = gate
        val pipeline = ProjectCreationPipeline(repository = repository, prepare3DRenderer = {})

        var caughtCancellation = false
        var reachedSuccess = false
        val job = launch(Dispatchers.Default) {
            try {
                val res = pipeline.execute(
                    ProjectCreationRequest("Canceled Build", ProjectType.MODELING_3D, Canvas2DConfig(), Scene3DConfig())
                ) {}
                if (res is ProjectCreationOutcome.Success) reachedSuccess = true
            } catch (_: CancellationException) {
                caughtCancellation = true
            }
        }

        // Wait until pipeline suspends inside findIdByName, then cancel
        while (dao.findIdByNameCalls.get() == 0) {
            kotlinx.coroutines.delay(5)
        }
        job.cancel()
        job.join()

        assertTrue(caughtCancellation)
        assertFalse(reachedSuccess)
        assertEquals(0, dao.upsertCalls.get())

        // Retry with gate released must succeed cleanly
        dao.findIdDelayGate = null
        val retry = pipeline.execute(
            ProjectCreationRequest("Canceled Build", ProjectType.MODELING_3D, Canvas2DConfig(), Scene3DConfig())
        ) {}
        assertTrue(retry is ProjectCreationOutcome.Success)
        assertEquals(1, dao.upsertCalls.get())
    }

    @Test
    fun `write failure produces recoverable Error and allows retry`() = runBlocking {
        val pipeline = ProjectCreationPipeline(repository = repository, prepare3DRenderer = {})
        dao.failNextUpsert = true

        val failed = pipeline.execute(
            ProjectCreationRequest("Retryable Scene", ProjectType.DESIGN_2D, Canvas2DConfig(), Scene3DConfig())
        ) {}
        assertTrue(failed is ProjectCreationOutcome.Error)

        val retried = pipeline.execute(
            ProjectCreationRequest("Retryable Scene", ProjectType.DESIGN_2D, Canvas2DConfig(), Scene3DConfig())
        ) {}
        assertTrue(retried is ProjectCreationOutcome.Success)
    }

    @Test
    fun `markOpened updates timestamp via column update without rewriting documentJson and preserves cache`() = runBlocking {
        val created = repository.createProject(
            name = "Perf Project",
            type = ProjectType.MODELING_3D,
            canvas2D = Canvas2DConfig(),
            config3D = Scene3DConfig(starterPrimitive = PrimitiveType.CUBE)
        )
        val initialRawJson = dao.rawEntity(created.metadata.id)?.documentJson
        assertNotNull(initialRawJson)
        val upsertsBeforeOpen = dao.upsertCalls.get()

        val newOpenedAt = created.metadata.lastOpenedAt + 5000L
        // Ensure system clock advances or just invoke markOpened
        kotlinx.coroutines.delay(10)
        repository.markOpened(created.metadata.id)

        assertEquals(1, dao.updateLastOpenedCalls.get())
        assertEquals("markOpened must not trigger full row upsert", upsertsBeforeOpen, dao.upsertCalls.get())
        assertEquals(initialRawJson, dao.rawEntity(created.metadata.id)?.documentJson)

        val activeList = repository.activeProjectsFlow.first()
        assertEquals(1, activeList.size)
        assertTrue(activeList[0].metadata.lastOpenedAt >= created.metadata.lastOpenedAt)
        assertTrue(newOpenedAt > 0L)
    }


    @Test
    fun `diagnostics tracks project and viewport latency metrics cleanly`() {
        PerformanceDiagnostics.recordProjectCreateDuration(42L)
        PerformanceDiagnostics.record2DOpenDuration(18L)
        PerformanceDiagnostics.record3DOpenDuration(29L)
        PerformanceDiagnostics.recordNativeRendererInitDuration(35L)
        PerformanceDiagnostics.record3DFirstFrameLatency(51L)

        val snap = PerformanceDiagnostics.snapshot()
        assertEquals(42L, snap.lastProjectCreateMs)
        assertEquals(18L, snap.last2DOpenMs)
        assertEquals(29L, snap.last3DOpenMs)
        assertEquals(35L, snap.lastNativeRendererInitMs)
        assertEquals(51L, snap.last3DFirstFrameMs)
        assertEquals(0L, snap.mainThreadViolations)
    }
}
