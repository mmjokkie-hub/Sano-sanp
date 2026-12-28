#include "CefIntegration.h"

#include <dlfcn.h>
#include <algorithm>
#include <cstring>
#include <string>
#include <unordered_map>
#include <vector>

#include "../main.h"
#include "../game/game.h"
#include "../game/camera.h"
#include "../game/RW/RenderWare.h"
#include "../game/object.h"
#include "../net/netgame.h"
#include "../gui/gui.h"

#include "sampcef.h"

extern CGame *pGame;
extern CNetGame *pNetGame;
extern UI *pUI;
extern bool g_bDialogVisible;

namespace {
    struct Api {
        decltype(&sampcef_initialize) initialize = nullptr;
        decltype(&sampcef_shutdown) shutdown = nullptr;
        decltype(&sampcef_connect) connect = nullptr;
        decltype(&sampcef_disconnect) disconnect = nullptr;
        decltype(&sampcef_process) process = nullptr;
        decltype(&sampcef_set_game_state) setGameState = nullptr;
        decltype(&sampcef_set_listener) setListener = nullptr;
        decltype(&sampcef_input_blocked) inputBlocked = nullptr;
        decltype(&sampcef_attached_objects) attachedObjects = nullptr;
        decltype(&sampcef_object_browsers) objectBrowsers = nullptr;
        decltype(&sampcef_browser_texture) browserTexture = nullptr;
        decltype(&sampcef_browser_attach_texture) attachTexture = nullptr;
        decltype(&sampcef_browser_frame) browserFrame = nullptr;
        decltype(&sampcef_on_gl_reset) onGlReset = nullptr;
    };

    struct BrowserTexture {
        RwTexture *texture = nullptr;
        int width = 0;
        int height = 0;
        std::vector<uint8_t> staging;
    };

    struct RenderState {
        std::vector<uint32_t> browsers;
        std::vector<SampCefIntegration::MaterialSwap> *swaps;
    };

    constexpr float kObjectAmbient = 16.0f;
    constexpr int kMaxBrowsersPerObject = 16;

    Api api;
    void *library = nullptr;
    bool ready = false;
    bool inputBlocked = false;
    int lastGameState = -1;
    CNetGame *trackedNetGame = nullptr;
    char lastConnectedHost[256] = {};
    int lastConnectedPort = 0;
    bool connectSent = false;

    std::unordered_map<uint32_t, BrowserTexture> textures;
    std::unordered_map<uint32_t, std::string> textureNames;
    std::unordered_map<ENTITY_TYPE *, int32_t> attachedEntities;
    std::vector<int32_t> attachedObjects;

    template <typename T>
    bool Bind(T &target, const char *name) {
        target = reinterpret_cast<T>(dlsym(library, name));
        return target != nullptr;
    }

    bool BindAll() {
        return Bind(api.initialize, "sampcef_initialize")
            && Bind(api.shutdown, "sampcef_shutdown")
            && Bind(api.connect, "sampcef_connect")
            && Bind(api.disconnect, "sampcef_disconnect")
            && Bind(api.process, "sampcef_process")
            && Bind(api.setGameState, "sampcef_set_game_state")
            && Bind(api.setListener, "sampcef_set_listener")
            && Bind(api.inputBlocked, "sampcef_input_blocked")
            && Bind(api.attachedObjects, "sampcef_attached_objects")
            && Bind(api.objectBrowsers, "sampcef_object_browsers")
            && Bind(api.browserTexture, "sampcef_browser_texture")
            && Bind(api.attachTexture, "sampcef_browser_attach_texture")
            && Bind(api.browserFrame, "sampcef_browser_frame")
            && Bind(api.onGlReset, "sampcef_on_gl_reset");
    }

    CObject *FindObject(int32_t objectId) {
        if (!pNetGame || objectId < 0 || objectId >= MAX_OBJECTS) {
            return nullptr;
        }

        CObjectPool *pool = pNetGame->GetObjectPool();
        return pool ? pool->GetAt(static_cast<OBJECTID>(objectId)) : nullptr;
    }

    int HostObjectPosition(int32_t objectId, float *xyz) {
        CObject *object = FindObject(objectId);

        if (!object || !object->m_pEntity || !object->m_pEntity->mat) {
            return 0;
        }

        MATRIX4X4 mat{};
        object->GetMatrix(&mat);
        xyz[0] = mat.pos.X;
        xyz[1] = mat.pos.Y;
        xyz[2] = mat.pos.Z;
        return 1;
    }

    void HostInputBlocked(int blocked) {
        inputBlocked = blocked != 0;
    }

    void HostBrowserDestroyed(uint32_t browserId) {
        auto it = textures.find(browserId);

        if (it != textures.end()) {
            if (it->second.texture) {
                RwTextureDestroy(it->second.texture);
            }

            textures.erase(it);
        }

        textureNames.erase(browserId);
    }

    void HostBrowserCreated(uint32_t, int32_t) {
    }

    const std::string &TextureName(uint32_t browserId) {
        auto it = textureNames.find(browserId);

        if (it != textureNames.end()) {
            return it->second;
        }

        char name[64] = {};
        int32_t scale = 1;
        int length = api.browserTexture(browserId, name, sizeof(name), &scale);
        return textureNames.emplace(browserId, length > 0 ? std::string(name) : std::string()).first->second;
    }

    void UploadPixels(BrowserTexture &entry) {
        RwRaster *raster = entry.texture ? entry.texture->raster : nullptr;

        if (!raster) {
            return;
        }

        RwUInt8 *pixels = RwRasterLock(raster, 0, rwRASTERLOCKWRITE | rwRASTERLOCKNOFETCH);

        if (!pixels) {
            return;
        }

        const size_t row = static_cast<size_t>(entry.width) * 4;

        for (int y = 0; y < entry.height; ++y) {
            std::memcpy(pixels + static_cast<size_t>(y) * raster->stride, entry.staging.data() + y * row, row);
        }

        RwRasterUnlock(raster);
    }

    BrowserTexture *EnsureTexture(uint32_t browserId, RwTexture *original) {
        auto it = textures.find(browserId);

        if (it != textures.end() && it->second.texture) {
            return &it->second;
        }

        if (!original || !original->raster || !RwTextureCreate) {
            return nullptr;
        }

        int width = 0;
        int height = 0;

        if (!api.attachTexture(browserId, original->raster->width, original->raster->height, &width, &height)) {
            return nullptr;
        }

        RwRaster *raster = RwRasterCreate(
            width,
            height,
            32,
            static_cast<RwInt32>(rwRASTERTYPETEXTURE) | static_cast<RwInt32>(rwRASTERFORMAT8888)
        );

        if (!raster) {
            return nullptr;
        }

        RwTexture *texture = RwTextureCreate(raster);

        if (!texture) {
            RwRasterDestroy(raster);
            return nullptr;
        }

        texture->filterAddressing = (original->filterAddressing & 0xFF00u) | rwFILTERLINEAR;
        std::memset(texture->name, 0, sizeof(texture->name));
        std::strncpy(texture->name, "sampcef", sizeof(texture->name) - 1);

        BrowserTexture &entry = textures[browserId];
        entry.texture = texture;
        entry.width = width;
        entry.height = height;
        entry.staging.assign(static_cast<size_t>(width) * height * 4, 0);

        UploadPixels(entry);
        return &entry;
    }

    void UploadFrames() {
        for (auto &pair : textures) {
            BrowserTexture &entry = pair.second;

            if (!entry.texture || entry.staging.empty()) {
                continue;
            }

            if (api.browserFrame(pair.first, entry.staging.data(), entry.width * 4, entry.width, entry.height, 0)) {
                UploadPixels(entry);
            }
        }
    }

    void ReplaceInAtomic(RpAtomic *atomic, RenderState *state) {
        if (!atomic || !atomic->geometry) {
            return;
        }

        RpMaterialList &list = atomic->geometry->matList;

        for (uint32_t browserId : state->browsers) {
            const std::string &name = TextureName(browserId);

            if (name.empty()) {
                continue;
            }

            for (int index = 0; index < list.numMaterials; ++index) {
                RpMaterial *material = list.materials[index];

                if (!material || !material->texture || !std::strstr(material->texture->name, name.c_str())) {
                    continue;
                }

                BrowserTexture *replacement = EnsureTexture(browserId, material->texture);

                if (!replacement) {
                    continue;
                }

                state->swaps->push_back({material, material->texture, material->surfaceProps});

                material->surfaceProps.ambient = kObjectAmbient;
                material->surfaceProps.diffuse = 0.0f;
                material->surfaceProps.specular = 0.0f;
                material->texture = replacement->texture;
                break;
            }
        }
    }

    RpAtomic *AtomicCallback(RpAtomic *atomic, void *data) {
        ReplaceInAtomic(atomic, static_cast<RenderState *>(data));
        return atomic;
    }

    RwObject *FrameObjectCallback(RwObject *object, void *data) {
        if (object && object->type == rpATOMIC) {
            ReplaceInAtomic(reinterpret_cast<RpAtomic *>(object), static_cast<RenderState *>(data));
        }

        return object;
    }

    void RefreshAttachedEntities() {
        attachedEntities.clear();

        int count = api.attachedObjects(nullptr, 0);

        if (count <= 0) {
            return;
        }

        attachedObjects.resize(static_cast<size_t>(count));
        count = api.attachedObjects(attachedObjects.data(), count);

        for (int index = 0; index < count && index < static_cast<int>(attachedObjects.size()); ++index) {
            CObject *object = FindObject(attachedObjects[index]);

            if (object && object->m_pEntity) {
                attachedEntities[object->m_pEntity] = attachedObjects[index];
            }
        }
    }

    void TrackServer() {
        if (!pNetGame) {
            if (trackedNetGame || connectSent) {
                api.connect(nullptr, 0);
                trackedNetGame = nullptr;
                lastGameState = -1;
                lastConnectedHost[0] = '\0';
                lastConnectedPort = 0;
                connectSent = false;
            }

            return;
        }

        if (trackedNetGame != pNetGame) {
            trackedNetGame = pNetGame;
            lastGameState = -1;
            lastConnectedHost[0] = '\0';
            lastConnectedPort = 0;
            connectSent = false;
        }

        int state = pNetGame->GetGameState();

        if (lastGameState == GAMESTATE_CONNECTED && state != GAMESTATE_CONNECTED) {
            api.disconnect();
            connectSent = false;
        }

        lastGameState = state;

        const char *host = pNetGame->m_szHostOrIp;
        int port = pNetGame->m_iPort;
        if (!host || host[0] == '\0' || port <= 0 || port > 65533) {
            return;
        }

        if (!connectSent
            || lastConnectedPort != port
            || std::strncmp(lastConnectedHost, host, sizeof(lastConnectedHost) - 1) != 0)
        {
            std::strncpy(lastConnectedHost, host, sizeof(lastConnectedHost) - 1);
            lastConnectedHost[sizeof(lastConnectedHost) - 1] = '\0';
            lastConnectedPort = port;
            connectSent = true;
            FLog("sampcef: configuring CEF target %s:%d (CEF UDP %d)", host, port, port + 2);
            api.connect(lastConnectedHost, static_cast<uint16_t>(port));
        }
    }

    void UpdateGameState() {
        bool menuActive = pGame && pGame->IsGamePaused();
        // Do not guess unverified GTA 2.00 FrontEndMenuManager SFX byte offset (0x32 was 2.10).
        float sfxVolume = 1.0f;

        bool inputActive = g_bDialogVisible
            || (pUI && ((pUI->keyboard() && pUI->keyboard()->visible())
                     || (pUI->dialog() && pUI->dialog()->visible())));

        api.setGameState(menuActive ? 1 : 0, sfxVolume, inputActive ? 1 : 0);
    }

    void UpdateListener() {
        if (!pGame) {
            return;
        }

        CPlayerPed *player = pGame->FindPlayerPed();
        CCamera *camera = pGame->GetCamera();

        if (!player || !player->m_pEntity || !player->m_pEntity->mat || !camera || !camera->m_matPos) {
            return;
        }

        MATRIX4X4 playerMat{};
        player->GetMatrix(&playerMat);
        MATRIX4X4 camMat{};
        camera->GetMatrix(&camMat);

        const float listenerPosition[3] = {playerMat.pos.X, playerMat.pos.Y, playerMat.pos.Z};
        const float listenerFront[3] = {camMat.at.X, camMat.at.Y, camMat.at.Z};
        const float listenerUp[3] = {camMat.up.X, camMat.up.Y, camMat.up.Z};

        api.setListener(listenerPosition, listenerFront, listenerUp, nullptr);
    }
}

namespace SampCefIntegration {
    bool Initialize() {
        if (ready) {
            return true;
        }

        library = dlopen("libsampcef.so", RTLD_NOW);

        if (!library) {
            FLog("sampcef: dlopen(libsampcef.so) failed: %s", dlerror());
            return false;
        }

        if (!BindAll()) {
            FLog("sampcef: incompatible libsampcef.so exports");
            dlclose(library);
            library = nullptr;
            return false;
        }

        Dl_info dlInfo{};
        if (dladdr(reinterpret_cast<void *>(api.initialize), &dlInfo) && dlInfo.dli_fbase) {
            FLog("libsampcef.so: 0x%lx", static_cast<unsigned long>(reinterpret_cast<uintptr_t>(dlInfo.dli_fbase)));
        }

        static sampcef_host_t host = {
            sizeof(sampcef_host_t),
            HostObjectPosition,
            HostInputBlocked,
            HostBrowserDestroyed,
            HostBrowserCreated,
        };

        const char *gameDir = CGame::GetDataDirectory();
        if (!gameDir || gameDir[0] == '\0') {
            gameDir = "/sdcard/Android/data/com.xyron.game/files/";
        }

        if (!api.initialize(gameDir, &host)) {
            FLog("sampcef: sampcef_initialize failed for gameDir=%s", gameDir);
            return false;
        }

        ready = true;
        FLog("sampcef: initialized (GTA 2.00 + RenderWare 3D object hook ready)");
        return true;
    }

    void Process() {
        if (!ready) {
            return;
        }

        TrackServer();
        UpdateGameState();
        UpdateListener();

        api.process();

        RefreshAttachedEntities();
        UploadFrames();
    }

    bool IsInputBlocked() {
        return ready && inputBlocked;
    }

    void ApplyObjectMaterials(ENTITY_TYPE *entity, std::vector<MaterialSwap> &swaps) {
        if (!ready || !entity || attachedEntities.empty()) {
            return;
        }

        auto it = attachedEntities.find(entity);
        RwObject *rwObject = reinterpret_cast<RwObject *>(entity->pRwObject);

        if (it == attachedEntities.end() || !rwObject) {
            return;
        }

        uint32_t browsers[kMaxBrowsersPerObject];
        int count = api.objectBrowsers(it->second, browsers, kMaxBrowsersPerObject);

        if (count <= 0) {
            return;
        }

        RenderState state{
            std::vector<uint32_t>(browsers, browsers + std::min(count, kMaxBrowsersPerObject)),
            &swaps
        };

        if (rwObject->type == rpCLUMP && Rw_RpClumpForAllAtomics) {
            Rw_RpClumpForAllAtomics(reinterpret_cast<RpClump *>(rwObject), AtomicCallback, &state);
        } else if (rwObject->parent && RwFrameForAllObjects) {
            RwFrameForAllObjects(reinterpret_cast<RwFrame *>(rwObject->parent), FrameObjectCallback, &state);
        } else {
            AtomicCallback(reinterpret_cast<RpAtomic *>(rwObject), &state);
        }
    }

    void RestoreObjectMaterials(std::vector<MaterialSwap> &swaps) {
        for (auto swap = swaps.rbegin(); swap != swaps.rend(); ++swap) {
            if (swap->material) {
                swap->material->texture = swap->texture;
                swap->material->surfaceProps = swap->surfaceProps;
            }
        }
    }

    void OnGlReset() {
        if (!ready) {
            return;
        }

        for (auto &pair : textures) {
            if (pair.second.texture) {
                UploadPixels(pair.second);
            }
        }

        api.onGlReset();
    }

    void Shutdown() {
        if (!ready) {
            return;
        }

        api.shutdown();

        for (auto &pair : textures) {
            if (pair.second.texture && RwTextureDestroy) {
                RwTextureDestroy(pair.second.texture);
            }
        }

        textures.clear();
        textureNames.clear();
        attachedEntities.clear();
        ready = false;
    }
}
