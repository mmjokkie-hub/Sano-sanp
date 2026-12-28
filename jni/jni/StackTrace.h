#pragma once

#include "main.h"
#include <android/log.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <signal.h>
#include <stddef.h>
#include <stdint.h>
#include <ucontext.h>
#include <unistd.h>
#include <unwind.h>

extern uintptr_t g_libSAMP;
extern uintptr_t g_libGTASA;

namespace SampCrashLog {
    inline char* CrashLogPath() {
        static char path[512] = {};
        return path;
    }

    inline size_t SafeLen(const char* s) {
        if (!s) return 0;
        size_t n = 0;
        while (s[n] != '\0') ++n;
        return n;
    }

    inline void SetLogDirectory(const char* dir) {
        if (!dir || dir[0] == '\0') return;
        char* out = CrashLogPath();
        if (out[0] != '\0') return;

        size_t i = 0;
        while (dir[i] != '\0' && i + 16 < 512) {
            out[i] = dir[i];
            ++i;
        }
        if (i > 0 && out[i - 1] != '/') {
            out[i++] = '/';
        }
        const char* suffix = "samp_log.txt";
        for (size_t j = 0; suffix[j] != '\0' && i + 1 < 512; ++j) {
            out[i++] = suffix[j];
        }
        out[i] = '\0';
    }

    inline void WriteAll(int fd, const char* data, size_t len) {
        if (fd < 0 || !data || len == 0) return;
        size_t off = 0;
        while (off < len) {
            ssize_t w = write(fd, data + off, len - off);
            if (w <= 0) break;
            off += static_cast<size_t>(w);
        }
    }

    struct Buf {
        char data[512];
        size_t len;

        Buf() : len(0) { data[0] = '\0'; }

        void append(const char* s) {
            if (!s) return;
            for (size_t i = 0; s[i] != '\0' && len + 1 < sizeof(data); ++i) {
                data[len++] = s[i];
            }
            data[len] = '\0';
        }

        void appendChar(char c) {
            if (len + 1 < sizeof(data)) {
                data[len++] = c;
                data[len] = '\0';
            }
        }

        void appendHex(uintptr_t val) {
            append("0x");
            if (val == 0) {
                appendChar('0');
                return;
            }
            char tmp[16];
            int idx = 0;
            while (val > 0 && idx < 16) {
                uintptr_t nib = val & 0xFu;
                tmp[idx++] = static_cast<char>(nib < 10 ? ('0' + nib) : ('a' + (nib - 10)));
                val >>= 4;
            }
            while (idx > 0) {
                appendChar(tmp[--idx]);
            }
        }

        void appendDec(int val) {
            if (val < 0) {
                appendChar('-');
                unsigned int u = static_cast<unsigned int>(-(val + 1)) + 1u;
                char tmp[16];
                int idx = 0;
                while (u > 0 && idx < 16) {
                    tmp[idx++] = static_cast<char>('0' + (u % 10u));
                    u /= 10u;
                }
                while (idx > 0) appendChar(tmp[--idx]);
                return;
            }
            if (val == 0) {
                appendChar('0');
                return;
            }
            unsigned int u = static_cast<unsigned int>(val);
            char tmp[16];
            int idx = 0;
            while (u > 0 && idx < 16) {
                tmp[idx++] = static_cast<char>('0' + (u % 10u));
                u /= 10u;
            }
            while (idx > 0) appendChar(tmp[--idx]);
        }
    };

    inline void WriteLine(int fd, const char* line) {
        if (!line) return;
        __android_log_write(ANDROID_LOG_ERROR, "SAMP-CRASH", line);
        if (fd >= 0) {
            WriteAll(fd, line, SafeLen(line));
            WriteAll(fd, "\n", 1);
        }
    }

    inline const char* BaseName(const char* path) {
        if (!path) return "";
        const char* last = path;
        for (const char* p = path; *p != '\0'; ++p) {
            if (*p == '/') last = p + 1;
        }
        return last;
    }

    inline void CopyShort(char* dst, size_t cap, const char* src) {
        if (!dst || cap == 0) return;
        if (!src) {
            dst[0] = '\0';
            return;
        }
        size_t i = 0;
        while (src[i] != '\0' && i + 1 < cap) {
            dst[i] = src[i];
            ++i;
        }
        dst[i] = '\0';
    }

    inline uintptr_t ParseHexToken(const char* line, size_t len, size_t* pos) {
        uintptr_t v = 0;
        size_t i = *pos;
        while (i < len) {
            char c = line[i];
            if (c >= '0' && c <= '9') {
                v = (v << 4) | static_cast<uintptr_t>(c - '0');
            } else if (c >= 'a' && c <= 'f') {
                v = (v << 4) | static_cast<uintptr_t>(c - 'a' + 10);
            } else if (c >= 'A' && c <= 'F') {
                v = (v << 4) | static_cast<uintptr_t>(c - 'A' + 10);
            } else {
                break;
            }
            ++i;
        }
        *pos = i;
        return v;
    }

    inline bool LookupMapsRange(uintptr_t addr, char* outName, size_t outCap, uintptr_t* outBase) {
        int mfd = open("/proc/self/maps", O_RDONLY);
        if (mfd < 0) return false;

        char chunk[1024];
        char line[512];
        size_t lineLen = 0;
        bool found = false;
        uintptr_t trackedBase = 0;
        char trackedName[128] = {};

        while (!found) {
            ssize_t n = read(mfd, chunk, sizeof(chunk));
            if (n <= 0) break;
            for (ssize_t i = 0; i < n; ++i) {
                char c = chunk[i];
                if (c == '\n') {
                    line[lineLen] = '\0';
                    size_t p = 0;
                    uintptr_t start = ParseHexToken(line, lineLen, &p);
                    if (p < lineLen && line[p] == '-') {
                        ++p;
                        uintptr_t end = ParseHexToken(line, lineLen, &p);
                        // Extract path/name from end of line (last space-delimited token if path starts with / or [)
                        size_t nameStart = lineLen;
                        for (size_t k = lineLen; k > 0; --k) {
                            if (line[k - 1] == ' ') {
                                nameStart = k;
                                break;
                            }
                        }
                        const char* segName = (nameStart < lineLen) ? BaseName(line + nameStart) : "[anon]";
                        if (segName[0] == '\0') segName = "[anon]";

                        bool sameLib = false;
                        if (trackedName[0] != '\0' && segName[0] != '\0') {
                            size_t a = 0;
                            while (trackedName[a] != '\0' && trackedName[a] == segName[a]) ++a;
                            sameLib = (trackedName[a] == '\0' && segName[a] == '\0');
                        }
                        if (!sameLib) {
                            CopyShort(trackedName, sizeof(trackedName), segName);
                            trackedBase = start;
                        }

                        if (addr >= start && addr < end) {
                            CopyShort(outName, outCap, segName);
                            *outBase = trackedBase ? trackedBase : start;
                            found = true;
                            break;
                        }
                    }
                    lineLen = 0;
                } else if (lineLen + 1 < sizeof(line)) {
                    line[lineLen++] = c;
                }
            }
        }
        close(mfd);
        return found;
    }

    inline void ResolveAddress(uintptr_t addr, char* libOut, size_t libCap, uintptr_t* offsetOut, const char** symOut) {
        CopyShort(libOut, libCap, "<unknown>");
        *offsetOut = 0;
        if (symOut) *symOut = nullptr;

        if (addr == 0) {
            CopyShort(libOut, libCap, "NULL");
            return;
        }

        Dl_info info{};
        if (dladdr(reinterpret_cast<void*>(addr), &info)) {
            if (symOut && info.dli_sname) {
                *symOut = info.dli_sname;
            }
            if (info.dli_fname && info.dli_fbase) {
                uintptr_t base = reinterpret_cast<uintptr_t>(info.dli_fbase);
                if (addr >= base) {
                    CopyShort(libOut, libCap, BaseName(info.dli_fname));
                    *offsetOut = addr - base;
                    return;
                }
            }
        }

        uintptr_t mapBase = 0;
        if (LookupMapsRange(addr, libOut, libCap, &mapBase) && addr >= mapBase) {
            *offsetOut = addr - mapBase;
            return;
        }
    }

    inline void LogAddr(int fd, const char* label, uintptr_t addr) {
        char lib[128];
        uintptr_t off = 0;
        const char* sym = nullptr;
        ResolveAddress(addr, lib, sizeof(lib), &off, &sym);

        Buf b;
        b.append(label);
        b.append(": ");
        b.appendHex(addr);
        b.append(" (");
        b.append(lib);
        b.append(" + ");
        b.appendHex(off);
        b.append(")");
        if (sym) {
            b.append(" [");
            b.append(sym);
            b.append("]");
        }
        if (g_libGTASA && addr >= g_libGTASA && (addr - g_libGTASA) < 0x02000000u) {
            b.append(" | gta+");
            b.appendHex(addr - g_libGTASA);
        }
        if (g_libSAMP && addr >= g_libSAMP && (addr - g_libSAMP) < 0x02000000u) {
            b.append(" | samp+");
            b.appendHex(addr - g_libSAMP);
        }
        WriteLine(fd, b.data);
    }

    struct TraceCtx {
        int fd;
        int depth;
    };

    inline _Unwind_Reason_Code TraceCallback(_Unwind_Context* uwCtx, void* arg) {
        TraceCtx* ctx = static_cast<TraceCtx*>(arg);
        if (!ctx || ctx->depth >= 32) {
            return _URC_END_OF_STACK;
        }
        uintptr_t pc = _Unwind_GetIP(uwCtx);
        if (pc == 0) {
            return _URC_END_OF_STACK;
        }

        char lib[128];
        uintptr_t off = 0;
        const char* sym = nullptr;
        ResolveAddress(pc, lib, sizeof(lib), &off, &sym);

        Buf b;
        b.append("  #");
        if (ctx->depth < 10) b.appendChar('0');
        b.appendDec(ctx->depth);
        b.append(" pc ");
        b.appendHex(off);
        b.append(" ");
        b.append(lib);
        b.append(" (abs ");
        b.appendHex(pc);
        if (sym) {
            b.append(", ");
            b.append(sym);
        }
        b.append(")");
        WriteLine(ctx->fd, b.data);

        ctx->depth++;
        return _URC_NO_REASON;
    }

    inline const char* SignalName(int signum) {
        switch (signum) {
            case SIGSEGV: return "SIGSEGV";
            case SIGABRT: return "SIGABRT";
            case SIGFPE: return "SIGFPE";
            case SIGBUS: return "SIGBUS";
            default: return "SIGNAL";
        }
    }

    inline int OpenCrashFd() {
        const char* path = CrashLogPath();
        if (path[0] == '\0') {
            SetLogDirectory(CGame::GetDataDirectory());
            path = CrashLogPath();
        }
        if (path[0] == '\0') return -1;
        return open(path, O_WRONLY | O_CREAT | O_APPEND, 0644);
    }

    inline void LogSignal(int signum, siginfo_t* info, void* contextPtr) {
        int fd = OpenCrashFd();

        WriteLine(fd, "============ NATIVE CRASH ============");
        {
            Buf b;
            b.append("Signal: ");
            b.append(SignalName(signum));
            b.append(" (");
            b.appendDec(signum);
            b.append(")");
            if (info) {
                b.append(" si_code=");
                b.appendDec(info->si_code);
            }
            WriteLine(fd, b.data);
        }

        if (info) {
            LogAddr(fd, "Fault addr", reinterpret_cast<uintptr_t>(info->si_addr));
        }

        ucontext_t* ctx = static_cast<ucontext_t*>(contextPtr);
        if (ctx) {
            LogAddr(fd, "PC", static_cast<uintptr_t>(ctx->uc_mcontext.arm_pc));
            LogAddr(fd, "LR", static_cast<uintptr_t>(ctx->uc_mcontext.arm_lr));

            Buf r1;
            r1.append("r0="); r1.appendHex(ctx->uc_mcontext.arm_r0);
            r1.append(" r1="); r1.appendHex(ctx->uc_mcontext.arm_r1);
            r1.append(" r2="); r1.appendHex(ctx->uc_mcontext.arm_r2);
            r1.append(" r3="); r1.appendHex(ctx->uc_mcontext.arm_r3);
            WriteLine(fd, r1.data);

            Buf r2;
            r2.append("r4="); r2.appendHex(ctx->uc_mcontext.arm_r4);
            r2.append(" r5="); r2.appendHex(ctx->uc_mcontext.arm_r5);
            r2.append(" r6="); r2.appendHex(ctx->uc_mcontext.arm_r6);
            r2.append(" r7="); r2.appendHex(ctx->uc_mcontext.arm_r7);
            WriteLine(fd, r2.data);

            Buf r3;
            r3.append("r8="); r3.appendHex(ctx->uc_mcontext.arm_r8);
            r3.append(" r9="); r3.appendHex(ctx->uc_mcontext.arm_r9);
            r3.append(" sl="); r3.appendHex(ctx->uc_mcontext.arm_r10);
            r3.append(" fp="); r3.appendHex(ctx->uc_mcontext.arm_fp);
            WriteLine(fd, r3.data);

            Buf r4;
            r4.append("ip="); r4.appendHex(ctx->uc_mcontext.arm_ip);
            r4.append(" sp="); r4.appendHex(ctx->uc_mcontext.arm_sp);
            r4.append(" lr="); r4.appendHex(ctx->uc_mcontext.arm_lr);
            r4.append(" pc="); r4.appendHex(ctx->uc_mcontext.arm_pc);
            WriteLine(fd, r4.data);
        }

        WriteLine(fd, "Backtrace:");
        TraceCtx tctx{fd, 0};
        _Unwind_Backtrace(TraceCallback, &tctx);
        WriteLine(fd, "======================================");

        if (fd >= 0) {
            fsync(fd);
            close(fd);
        }
    }
}

#define PRINT_CRASH_STATES(context) ((void)(context))

class CStackTrace
{
public:
    static void printBacktrace()
    {
        int fd = SampCrashLog::OpenCrashFd();
        SampCrashLog::WriteLine(fd, "------------ START BACKTRACE ------------");
        SampCrashLog::TraceCtx ctx{fd, 0};
        _Unwind_Backtrace(SampCrashLog::TraceCallback, &ctx);
        if (fd >= 0) {
            fsync(fd);
            close(fd);
        }
    }
};
