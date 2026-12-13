#include "mesh_gpu_cache.h"

#include <algorithm>
#include <cmath>

namespace heaven {

void GpuMesh::destroy() {
    if (triVao) { glDeleteVertexArrays(1, &triVao); triVao = 0; }
    if (wireVao) { glDeleteVertexArrays(1, &wireVao); wireVao = 0; }
    if (pointVao) { glDeleteVertexArrays(1, &pointVao); pointVao = 0; }
    if (normVao) { glDeleteVertexArrays(1, &normVao); normVao = 0; }

    if (posVbo) { glDeleteBuffers(1, &posVbo); posVbo = 0; }
    if (normVbo) { glDeleteBuffers(1, &normVbo); normVbo = 0; }
    if (colVbo) { glDeleteBuffers(1, &colVbo); colVbo = 0; }
    if (uvVbo) { glDeleteBuffers(1, &uvVbo); uvVbo = 0; }
    if (triEbo) { glDeleteBuffers(1, &triEbo); triEbo = 0; }
    if (wireEbo) { glDeleteBuffers(1, &wireEbo); wireEbo = 0; }
    if (pointEbo) { glDeleteBuffers(1, &pointEbo); pointEbo = 0; }

    if (normLinePosVbo) { glDeleteBuffers(1, &normLinePosVbo); normLinePosVbo = 0; }
    if (normLineColVbo) { glDeleteBuffers(1, &normLineColVbo); normLineColVbo = 0; }
    if (normLineEbo) { glDeleteBuffers(1, &normLineEbo); normLineEbo = 0; }

    cpuVertices.clear();
    cpuVertices.shrink_to_fit();
    cpuNormals.clear();
    cpuNormals.shrink_to_fit();
}

void GpuMesh::invalidateWithoutGlDelete() {
    triVao = 0; wireVao = 0; pointVao = 0; normVao = 0;
    posVbo = 0; normVbo = 0; colVbo = 0; uvVbo = 0;
    triEbo = 0; wireEbo = 0; pointEbo = 0;
    normLinePosVbo = 0; normLineColVbo = 0; normLineEbo = 0;
    cpuVertices.clear();
    cpuVertices.shrink_to_fit();
    cpuNormals.clear();
    cpuNormals.shrink_to_fit();
}

MeshGpuCache::~MeshGpuCache() {
    destroyAll();
}

void MeshGpuCache::bindInstanceMatrixAttribs(GLuint sharedInstanceVbo) {
    glBindBuffer(GL_ARRAY_BUFFER, sharedInstanceVbo);
    const GLsizei matStride = static_cast<GLsizei>(16 * sizeof(float));
    for (GLuint col = 0; col < 4; ++col) {
        GLuint loc = 3 + col;
        glEnableVertexAttribArray(loc);
        glVertexAttribPointer(
            loc,
            4,
            GL_FLOAT,
            GL_FALSE,
            matStride,
            reinterpret_cast<const void*>(static_cast<uintptr_t>(col * 4 * sizeof(float)))
        );
        glVertexAttribDivisor(loc, 1);
    }
}

void MeshGpuCache::bindCommonVertexAttribs(const GpuMesh& mesh, GLuint sharedInstanceVbo) {
    glBindBuffer(GL_ARRAY_BUFFER, mesh.posVbo);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, 3 * sizeof(float), nullptr);

    glBindBuffer(GL_ARRAY_BUFFER, mesh.normVbo);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(1, 3, GL_FLOAT, GL_FALSE, 3 * sizeof(float), nullptr);

    glBindBuffer(GL_ARRAY_BUFFER, mesh.colVbo);
    glEnableVertexAttribArray(2);
    glVertexAttribPointer(2, 4, GL_UNSIGNED_BYTE, GL_TRUE, 4 * sizeof(uint8_t), nullptr);

    if (mesh.uvVbo) {
        glBindBuffer(GL_ARRAY_BUFFER, mesh.uvVbo);
        glEnableVertexAttribArray(7);
        glVertexAttribPointer(7, 2, GL_FLOAT, GL_FALSE, 2 * sizeof(float), nullptr);
    }

    bindInstanceMatrixAttribs(sharedInstanceVbo);
}

GpuMesh* MeshGpuCache::find(const std::string& signature) {
    auto it = map_.find(signature);
    if (it == map_.end()) return nullptr;
    if (it->second.lruIt != lruOrder_.begin()) {
        lruOrder_.splice(lruOrder_.begin(), lruOrder_, it->second.lruIt);
    }
    return &it->second.mesh;
}

GpuMesh* MeshGpuCache::upload(PendingMeshData&& data, GLuint sharedInstanceVbo, size_t maxEntries) {
    auto existing = map_.find(data.signature);
    if (existing != map_.end()) {
        if (existing->second.lruIt != lruOrder_.begin()) {
            lruOrder_.splice(lruOrder_.begin(), lruOrder_, existing->second.lruIt);
        }
        return &existing->second.mesh;
    }

    evictIfNeeded(maxEntries > 1 ? maxEntries - 1 : 1);

    GpuMesh mesh;
    mesh.signature = data.signature;
    mesh.vertexCount = static_cast<uint32_t>(data.vertices.size() / 3);
    mesh.triIndexCount = static_cast<GLsizei>(data.triIndices.size());
    mesh.wireIndexCount = static_cast<GLsizei>(data.wireIndices.size());

    glGenBuffers(1, &mesh.posVbo);
    glBindBuffer(GL_ARRAY_BUFFER, mesh.posVbo);
    glBufferData(
        GL_ARRAY_BUFFER,
        static_cast<GLsizeiptr>(data.vertices.size() * sizeof(float)),
        data.vertices.empty() ? nullptr : data.vertices.data(),
        GL_STATIC_DRAW
    );

    glGenBuffers(1, &mesh.normVbo);
    glBindBuffer(GL_ARRAY_BUFFER, mesh.normVbo);
    glBufferData(
        GL_ARRAY_BUFFER,
        static_cast<GLsizeiptr>(data.normals.size() * sizeof(float)),
        data.normals.empty() ? nullptr : data.normals.data(),
        GL_STATIC_DRAW
    );

    glGenBuffers(1, &mesh.colVbo);
    glBindBuffer(GL_ARRAY_BUFFER, mesh.colVbo);
    glBufferData(
        GL_ARRAY_BUFFER,
        static_cast<GLsizeiptr>(data.colors.size() * sizeof(uint8_t)),
        data.colors.empty() ? nullptr : data.colors.data(),
        GL_STATIC_DRAW
    );

    if (data.uvs.size() < static_cast<size_t>(mesh.vertexCount) * 2) {
        data.uvs.assign(static_cast<size_t>(mesh.vertexCount) * 2, 0.0f);
    }
    glGenBuffers(1, &mesh.uvVbo);
    glBindBuffer(GL_ARRAY_BUFFER, mesh.uvVbo);
    glBufferData(
        GL_ARRAY_BUFFER,
        static_cast<GLsizeiptr>(data.uvs.size() * sizeof(float)),
        data.uvs.empty() ? nullptr : data.uvs.data(),
        GL_STATIC_DRAW
    );

    if (!data.triIndices.empty()) {
        glGenBuffers(1, &mesh.triEbo);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, mesh.triEbo);
        glBufferData(
            GL_ELEMENT_ARRAY_BUFFER,
            static_cast<GLsizeiptr>(data.triIndices.size() * sizeof(uint16_t)),
            data.triIndices.data(),
            GL_STATIC_DRAW
        );

        glGenVertexArrays(1, &mesh.triVao);
        glBindVertexArray(mesh.triVao);
        bindCommonVertexAttribs(mesh, sharedInstanceVbo);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, mesh.triEbo);
        glBindVertexArray(0);
    }

    if (!data.wireIndices.empty()) {
        glGenBuffers(1, &mesh.wireEbo);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, mesh.wireEbo);
        glBufferData(
            GL_ELEMENT_ARRAY_BUFFER,
            static_cast<GLsizeiptr>(data.wireIndices.size() * sizeof(uint16_t)),
            data.wireIndices.data(),
            GL_STATIC_DRAW
        );

        glGenVertexArrays(1, &mesh.wireVao);
        glBindVertexArray(mesh.wireVao);
        bindCommonVertexAttribs(mesh, sharedInstanceVbo);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, mesh.wireEbo);
        glBindVertexArray(0);
    }

    if (mesh.vertexCount <= 16384u) {
        mesh.cpuVertices = std::move(data.vertices);
        mesh.cpuNormals = std::move(data.normals);
    } else {
        std::vector<float>().swap(data.vertices);
        std::vector<float>().swap(data.normals);
    }

    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);

    lruOrder_.push_front(mesh.signature);
    Entry entry;
    entry.mesh = std::move(mesh);
    entry.lruIt = lruOrder_.begin();
    auto [insertedIt, _] = map_.emplace(entry.mesh.signature, std::move(entry));
    return &insertedIt->second.mesh;
}

bool MeshGpuCache::ensurePointVao(GpuMesh& mesh, GLuint sharedInstanceVbo) {
    if (mesh.pointVao != 0) return true;
    if (mesh.vertexCount == 0 || mesh.posVbo == 0) return false;

    std::vector<uint16_t> indices(mesh.vertexCount);
    for (uint32_t i = 0; i < mesh.vertexCount; ++i) {
        indices[i] = static_cast<uint16_t>(i & 0xFFFFu);
    }
    mesh.pointIndexCount = static_cast<GLsizei>(mesh.vertexCount);

    glGenBuffers(1, &mesh.pointEbo);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, mesh.pointEbo);
    glBufferData(
        GL_ELEMENT_ARRAY_BUFFER,
        static_cast<GLsizeiptr>(indices.size() * sizeof(uint16_t)),
        indices.data(),
        GL_STATIC_DRAW
    );

    glGenVertexArrays(1, &mesh.pointVao);
    glBindVertexArray(mesh.pointVao);
    bindCommonVertexAttribs(mesh, sharedInstanceVbo);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, mesh.pointEbo);
    glBindVertexArray(0);

    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
    return true;
}

bool MeshGpuCache::ensureNormalsVao(GpuMesh& mesh, GLuint sharedInstanceVbo) {
    if (mesh.normVao != 0) return true;
    if (mesh.vertexCount == 0 || mesh.cpuVertices.size() < mesh.vertexCount * 3 || mesh.cpuNormals.size() < mesh.vertexCount * 3) {
        return false;
    }

    const uint32_t lineVerts = mesh.vertexCount * 2;
    std::vector<float> pos(lineVerts * 3);
    std::vector<uint8_t> col(lineVerts * 4);
    std::vector<uint16_t> idx(lineVerts);

    for (uint32_t i = 0; i < mesh.vertexCount; ++i) {
        uint32_t s = i * 3;
        float vx = mesh.cpuVertices[s];
        float vy = mesh.cpuVertices[s + 1];
        float vz = mesh.cpuVertices[s + 2];
        float nx = mesh.cpuNormals[s];
        float ny = mesh.cpuNormals[s + 1];
        float nz = mesh.cpuNormals[s + 2];
        float len = std::sqrt(nx * nx + ny * ny + nz * nz);
        if (len > 1e-5f) {
            float inv = 1.0f / len;
            nx *= inv; ny *= inv; nz *= inv;
        } else {
            nx = 0.0f; ny = 1.0f; nz = 0.0f;
        }

        uint32_t pBase = i * 6;
        pos[pBase] = vx;
        pos[pBase + 1] = vy;
        pos[pBase + 2] = vz;
        pos[pBase + 3] = vx + nx * 0.25f;
        pos[pBase + 4] = vy + ny * 0.25f;
        pos[pBase + 5] = vz + nz * 0.25f;

        uint32_t cBase = i * 8;
        col[cBase] = 0x22; col[cBase + 1] = 0xC5; col[cBase + 2] = 0x5E; col[cBase + 3] = 0xE6;
        col[cBase + 4] = 0x22; col[cBase + 5] = 0xC5; col[cBase + 6] = 0x5E; col[cBase + 7] = 0xE6;

        idx[i * 2] = static_cast<uint16_t>((i * 2) & 0xFFFFu);
        idx[i * 2 + 1] = static_cast<uint16_t>((i * 2 + 1) & 0xFFFFu);
    }

    mesh.normIndexCount = static_cast<GLsizei>(lineVerts);

    glGenBuffers(1, &mesh.normLinePosVbo);
    glBindBuffer(GL_ARRAY_BUFFER, mesh.normLinePosVbo);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(pos.size() * sizeof(float)), pos.data(), GL_STATIC_DRAW);

    glGenBuffers(1, &mesh.normLineColVbo);
    glBindBuffer(GL_ARRAY_BUFFER, mesh.normLineColVbo);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(col.size() * sizeof(uint8_t)), col.data(), GL_STATIC_DRAW);

    glGenBuffers(1, &mesh.normLineEbo);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, mesh.normLineEbo);
    glBufferData(GL_ELEMENT_ARRAY_BUFFER, static_cast<GLsizeiptr>(idx.size() * sizeof(uint16_t)), idx.data(), GL_STATIC_DRAW);

    glGenVertexArrays(1, &mesh.normVao);
    glBindVertexArray(mesh.normVao);

    glBindBuffer(GL_ARRAY_BUFFER, mesh.normLinePosVbo);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, 3 * sizeof(float), nullptr);

    glBindBuffer(GL_ARRAY_BUFFER, mesh.normLineColVbo);
    glEnableVertexAttribArray(2);
    glVertexAttribPointer(2, 4, GL_UNSIGNED_BYTE, GL_TRUE, 4 * sizeof(uint8_t), nullptr);

    bindInstanceMatrixAttribs(sharedInstanceVbo);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, mesh.normLineEbo);
    glBindVertexArray(0);

    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);

    // Free CPU copies once normals VAO is generated
    mesh.cpuVertices.clear();
    mesh.cpuVertices.shrink_to_fit();
    mesh.cpuNormals.clear();
    mesh.cpuNormals.shrink_to_fit();
    return true;
}

void MeshGpuCache::evictIfNeeded(size_t maxEntries, std::vector<std::string>* evictedSigsOut) {
    while (map_.size() > maxEntries && !lruOrder_.empty()) {
        std::string eldest = lruOrder_.back();
        lruOrder_.pop_back();
        auto it = map_.find(eldest);
        if (it != map_.end()) {
            it->second.mesh.destroy();
            map_.erase(it);
            if (evictedSigsOut) evictedSigsOut->push_back(std::move(eldest));
        }
    }
}

void MeshGpuCache::destroyAll() {
    for (auto& kv : map_) {
        kv.second.mesh.destroy();
    }
    map_.clear();
    lruOrder_.clear();
}

void MeshGpuCache::invalidateAllWithoutGlDelete() {
    for (auto& kv : map_) {
        kv.second.mesh.invalidateWithoutGlDelete();
    }
    map_.clear();
    lruOrder_.clear();
}

} // namespace heaven
