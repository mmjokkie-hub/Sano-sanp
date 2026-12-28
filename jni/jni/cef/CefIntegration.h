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

    bool Initialize();
    void Process();
    bool IsInputBlocked();
    void OnGlReset();
    void Shutdown();

    void ApplyObjectMaterials(ENTITY_TYPE *entity, std::vector<MaterialSwap> &swaps);
    void RestoreObjectMaterials(std::vector<MaterialSwap> &swaps);
}
