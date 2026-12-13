#pragma once

#include <GLES3/gl3.h>
#include <cstdint>
#include <list>
#include <string>
#include <unordered_map>
#include <vector>

namespace heaven {

struct PendingMeshData {
    std::string signature;
    std::vector<float> vertices;      // 3 floats per vertex
    std::vector<float> normals;       // 3 floats per vertex
    std::vector<uint8_t> colors;      // 4 bytes (RGBA) per vertex
    std::vector<float> uvs;           // 2 floats per vertex
    std::vector<uint16_t> triIndices;
    std::vector<uint16_t> wireIndices;
};

struct GpuMesh {
    std::string signature;
    GLuint posVbo = 0;
    GLuint normVbo = 0;
    GLuint colVbo = 0;
    GLuint uvVbo = 0;
    GLuint triEbo = 0;
    GLuint wireEbo = 0;
    GLuint pointEbo = 0;

    GLuint normLinePosVbo = 0;
    GLuint normLineColVbo = 0;
    GLuint normLineEbo = 0;

    GLuint triVao = 0;
    GLuint wireVao = 0;
    GLuint pointVao = 0;
    GLuint normVao = 0;

    GLsizei triIndexCount = 0;
    GLsizei wireIndexCount = 0;
    GLsizei pointIndexCount = 0;
    GLsizei normIndexCount = 0;
    uint32_t vertexCount = 0;

    // Retained briefly for lazy normals-overlay buffer construction if requested
    std::vector<float> cpuVertices;
    std::vector<float> cpuNormals;

    void destroy();
    void invalidateWithoutGlDelete();
};

class MeshGpuCache {
public:
    MeshGpuCache() = default;
    ~MeshGpuCache();

    MeshGpuCache(const MeshGpuCache&) = delete;
    MeshGpuCache& operator=(const MeshGpuCache&) = delete;

    GpuMesh* find(const std::string& signature);
    GpuMesh* upload(PendingMeshData&& data, GLuint sharedInstanceVbo, size_t maxEntries);

    bool ensurePointVao(GpuMesh& mesh, GLuint sharedInstanceVbo);
    bool ensureNormalsVao(GpuMesh& mesh, GLuint sharedInstanceVbo);

    void evictIfNeeded(size_t maxEntries, std::vector<std::string>* evictedSigsOut = nullptr);
    void destroyAll();
    void invalidateAllWithoutGlDelete();

    size_t size() const { return map_.size(); }

private:
    static void bindCommonVertexAttribs(const GpuMesh& mesh, GLuint sharedInstanceVbo);
    static void bindInstanceMatrixAttribs(GLuint sharedInstanceVbo);

    std::list<std::string> lruOrder_;
    struct Entry {
        GpuMesh mesh;
        std::list<std::string>::iterator lruIt;
    };
    std::unordered_map<std::string, Entry> map_;
};

} // namespace heaven
