#pragma once

#include <vector>
#include "../game/RW/RenderWare.h"

struct _ENTITY_TYPE;
typedef struct _ENTITY_TYPE ENTITY_TYPE;

namespace SampCefIntegration {
    struct MaterialSwap {
        RpMaterial *material;
        RwTexture *texture;
        RwSurfaceProperties surfaceProps;
    };

#ifdef DISABLE_SAMP_CEF
    inline bool Initialize() { return false; }
    inline void Process() {}
    inline bool IsInputBlocked() { return false; }
    inline void OnGlReset() {}
    inline void Shutdown() {}

    inline void ApplyObjectMaterials(ENTITY_TYPE *, std::vector<MaterialSwap> &) {}
    inline void RestoreObjectMaterials(std::vector<MaterialSwap> &) {}
#else
    bool Initialize();
    void Process();
    bool IsInputBlocked();
    void OnGlReset();
    void Shutdown();

    void ApplyObjectMaterials(ENTITY_TYPE *entity, std::vector<MaterialSwap> &swaps);
    void RestoreObjectMaterials(std::vector<MaterialSwap> &swaps);
#endif
}
