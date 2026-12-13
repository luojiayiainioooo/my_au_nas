#define COBJMACROS
#define CINTERFACE
#define _WIN32_WINNT 0x0601
#include <windows.h>
#include <winhttp.h>
#include <uiautomation.h>
#include <shellapi.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <ctype.h>

#define MAX_SESS 128
#define MAX_CD 128

typedef struct {
    BOOL used, has_pending, bypass_pushed;
    WCHAR path[MAX_PATH];
    ULONGLONG offset, last_tick, bypass_ts;
    char bypass_step[32], bypass_summary[256];
} SessionSlot;

static WCHAR g_hostW[128], g_tokenW[256], g_logPath[MAX_PATH];
static INTERNET_PORT g_port = 5245;
static CRITICAL_SECTION g_logCs, g_cdCs;
static FILETIME g_startFt;
static SessionSlot g_sessions[MAX_SESS];
static struct { char key[64]; ULONGLONG ts; } g_cds[MAX_CD];
static int g_cdIdx = 0;

static void copy_str(char *d, size_t c, const char *s) { size_t i = 0; if (!c) return; if (s) while (s[i] && i + 1 < c) { d[i] = s[i]; i++; } d[i] = '\0'; }
static void trim_ascii(char *s) { char *p = s; while (*p && (unsigned char)*p <= ' ') p++; if (p != s) memmove(s, p, strlen(p) + 1); for (size_t l = strlen(s); l && (unsigned char)s[l - 1] <= ' ';) s[--l] = '\0'; }
static int w2u8(const WCHAR *w, char *o, int c) { int r = (w && o && c > 0) ? WideCharToMultiByte(CP_UTF8, 0, w, -1, o, c, NULL, NULL) : 0; if (r <= 0 && o && c > 0) o[0] = '\0'; return r > 0 ? r - 1 : 0; }
static BOOL existsW(const WCHAR *p, BOOL dir) { DWORD a = GetFileAttributesW(p); return a != INVALID_FILE_ATTRIBUTES && (dir ? (a & FILE_ATTRIBUTE_DIRECTORY) != 0 : !(a & FILE_ATTRIBUTE_DIRECTORY)); }
static void close_wh(HINTERNET a, HINTERNET b, HINTERNET c) { if (a) WinHttpCloseHandle(a); if (b) WinHttpCloseHandle(b); if (c) WinHttpCloseHandle(c); }

static void log_msg(const char *fmt, ...) {
    if (!g_logPath[0]) return;
    SYSTEMTIME st; GetLocalTime(&st); char buf[1024];
    int n = snprintf(buf, sizeof(buf), "[%04d-%02d-%02d %02d:%02d:%02d] ", st.wYear, st.wMonth, st.wDay, st.wHour, st.wMinute, st.wSecond);
    va_list ap; va_start(ap, fmt); if (n > 0 && (size_t)n < sizeof(buf)) vsnprintf(buf + n, sizeof(buf) - (size_t)n, fmt, ap); va_end(ap);
    size_t l = strlen(buf); if (l + 3 < sizeof(buf)) memcpy(buf + l, "\r\n", 3);
    EnterCriticalSection(&g_logCs);
    HANDLE h = CreateFileW(g_logPath, FILE_APPEND_DATA, FILE_SHARE_READ | FILE_SHARE_WRITE, NULL, OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
    if (h != INVALID_HANDLE_VALUE) { DWORD wr = 0; WriteFile(h, buf, (DWORD)strlen(buf), &wr, NULL); CloseHandle(h); }
    LeaveCriticalSection(&g_logCs);
}

static BOOL load_config(void) {
    WCHAR dir[MAX_PATH] = {0}, par[MAX_PATH] = {0}, c[4][MAX_PATH], cred[MAX_PATH] = {0};
    GetModuleFileNameW(NULL, dir, MAX_PATH); WCHAR *sl = wcsrchr(dir, L'\\'); if (sl) *sl = L'\0';
    wcscpy(par, dir); sl = wcsrchr(par, L'\\'); if (sl) *sl = L'\0';
    const WCHAR *bn = wcsrchr(dir, L'\\');
    if (bn && !_wcsicmp(bn + 1, L".local")) swprintf(g_logPath, MAX_PATH, L"%ls\\ai_agent_hub.log", dir);
    else {
        swprintf(c[0], MAX_PATH, L"%ls\\.local", dir); swprintf(c[1], MAX_PATH, L"%ls\\.local", par);
        if (existsW(c[0], TRUE)) swprintf(g_logPath, MAX_PATH, L"%ls\\ai_agent_hub.log", c[0]);
        else if (existsW(c[1], TRUE)) swprintf(g_logPath, MAX_PATH, L"%ls\\ai_agent_hub.log", c[1]);
        else swprintf(g_logPath, MAX_PATH, L"%ls\\ai_agent_hub.log", dir);
    }
    swprintf(c[0], MAX_PATH, L"%ls\\credentials.txt", dir); swprintf(c[1], MAX_PATH, L"%ls\\.local\\credentials.txt", dir);
    swprintf(c[2], MAX_PATH, L"%ls\\.local\\credentials.txt", par); c[3][0] = L'\0';
    for (int i = 0; i < 3 && !cred[0]; i++) if (existsW(c[i], FALSE)) wcscpy(cred, c[i]);
    char host[128] = {0}, port[32] = "5245", tok[256] = {0}, ln[512], env[256];
    FILE *fp = cred[0] ? _wfopen(cred, L"rb") : NULL;
    if (fp) {
        while (fgets(ln, sizeof(ln), fp)) {
            char *p = ln; if ((unsigned char)p[0] == 0xEF && (unsigned char)p[1] == 0xBB && (unsigned char)p[2] == 0xBF) p += 3;
            trim_ascii(p); if (!p[0] || p[0] == '#') continue;
            char *eq = strchr(p, '='); if (!eq) continue; *eq = '\0';
            char *k = p, *v = eq + 1; trim_ascii(k); trim_ascii(v); size_t vl = strlen(v);
            if (vl >= 2 && ((v[0] == '"' && v[vl - 1] == '"') || (v[0] == '\'' && v[vl - 1] == '\''))) { memmove(v, v + 1, vl - 2); v[vl - 2] = '\0'; }
            if (!strcmp(k, "OPPO_LAN_IP") && v[0]) copy_str(host, sizeof(host), v);
            else if (!strcmp(k, "HUB_PORT") && v[0]) copy_str(port, sizeof(port), v);
            else if (!strcmp(k, "HUB_API_TOKEN") && v[0]) copy_str(tok, sizeof(tok), v);
        }
        fclose(fp);
    }
    if (GetEnvironmentVariableA("MY_AU_NAS_HOST", env, sizeof(env)) > 0 && env[0]) copy_str(host, sizeof(host), env);
    if (GetEnvironmentVariableA("MY_AU_NAS_PORT", env, sizeof(env)) > 0 && env[0]) copy_str(port, sizeof(port), env);
    if (GetEnvironmentVariableA("MY_AU_NAS_TOKEN", env, sizeof(env)) > 0 && env[0]) copy_str(tok, sizeof(tok), env);
    trim_ascii(host); trim_ascii(port); trim_ascii(tok);
    if (!strncmp(host, "http://", 7)) memmove(host, host + 7, strlen(host + 7) + 1); else if (!strncmp(host, "https://", 8)) memmove(host, host + 8, strlen(host + 8) + 1);
    for (size_t hl = strlen(host); hl && host[hl - 1] == '/';) host[--hl] = '\0';
    int pv = atoi(port); g_port = (pv > 0 && pv <= 65535) ? (INTERNET_PORT)pv : 5245;
    BOOL bad = (!host[0] || !tok[0]);
    for (const char *q = host; !bad && *q; q++) if ((unsigned char)*q < 0x20 || *q == ' ') bad = TRUE;
    for (const char *q = tok; !bad && *q; q++) if ((unsigned char)*q < 0x20) bad = TRUE;
    if (bad) { log_msg("FAIL_CLOSED invalid or missing OPPO_LAN_IP / HUB_API_TOKEN"); return FALSE; }
    MultiByteToWideChar(CP_UTF8, 0, host, -1, g_hostW, 128); MultiByteToWideChar(CP_UTF8, 0, tok, -1, g_tokenW, 256);
    return TRUE;
}

static void json_escape(char *d, size_t cap, const char *s) {
    size_t i = 0; if (!s) s = "";
    for (; *s && i + 7 < cap; s++) {
        unsigned char c = (unsigned char)*s;
        if (c == '"' || c == '\\') { d[i++] = '\\'; d[i++] = (char)c; }
        else if (c == '\n' || c == '\r' || c == '\t') { d[i++] = '\\'; d[i++] = (c == '\n') ? 'n' : (c == '\r') ? 'r' : 't'; }
        else if (c < 0x20) i += (size_t)snprintf(d + i, cap - i, "\\u%04x", c);
        else d[i++] = (char)c;
    }
    d[i] = '\0';
}

static const char *read_jstr(const char *p, char *out, size_t cap) {
    if (*p != '"') return p;
    size_t pos = 0;
    for (p++; *p && *p != '"';) {
        if (*p == '\\' && p[1]) {
            char c = *++p;
            if (c == 'u' && isxdigit((unsigned char)p[1]) && isxdigit((unsigned char)p[2]) && isxdigit((unsigned char)p[3]) && isxdigit((unsigned char)p[4])) {
                char hx[5] = {p[1], p[2], p[3], p[4], 0}; unsigned int cp = (unsigned int)strtoul(hx, NULL, 16);
                if (out && cap > 1 && !(cp >= 0xD800 && cp <= 0xDFFF)) {
                    if (cp < 0x80 && pos + 1 < cap) out[pos++] = (char)cp;
                    else if (cp < 0x800 && pos + 2 < cap) { out[pos++] = (char)(0xC0 | (cp >> 6)); out[pos++] = (char)(0x80 | (cp & 0x3F)); }
                    else if (cp >= 0x800 && pos + 3 < cap) { out[pos++] = (char)(0xE0 | (cp >> 12)); out[pos++] = (char)(0x80 | ((cp >> 6) & 0x3F)); out[pos++] = (char)(0x80 | (cp & 0x3F)); }
                }
                p += 5; continue;
            }
            if (out && pos + 1 < cap) out[pos++] = (c == 'n') ? '\n' : (c == 'r') ? '\r' : (c == 't') ? '\t' : c;
            p++;
        } else { if (out && pos + 1 < cap) out[pos++] = *p; p++; }
    }
    if (out && cap > 0) out[pos < cap ? pos : cap - 1] = '\0';
    return (*p == '"') ? p + 1 : p;
}

static const char *skip_jval(const char *p) {
    while (*p && (unsigned char)*p <= ' ') p++;
    if (*p == '"') return read_jstr(p, NULL, 0);
    if (*p == '{' || *p == '[') { for (int d = 0; *p;) { if (*p == '"') { p = read_jstr(p, NULL, 0); continue; } if (*p == '{' || *p == '[') d++; else if ((*p == '}' || *p == ']') && --d <= 0) return p + 1; p++; } return p; }
    while (*p && *p != ',' && *p != '}' && *p != ']' && (unsigned char)*p > ' ') p++;
    return p;
}

static void parse_tx(const char *ln, char *step, char *type, char *st, char *cnt, size_t ccap, const char **tcs, size_t *tcl) {
    step[0] = type[0] = st[0] = cnt[0] = '\0'; *tcs = NULL; *tcl = 0;
    const char *p = ln; while (*p && (unsigned char)*p <= ' ') p++;
    if (*p != '{') return;
    for (p++; *p;) {
        while (*p && ((unsigned char)*p <= ' ' || *p == ',')) p++;
        if (*p == '}' || !*p) break;
        if (*p != '"') { p++; continue; }
        char key[64]; p = read_jstr(p, key, sizeof(key)); while (*p && (unsigned char)*p <= ' ') p++;
        if (*p != ':') continue;
        p++; while (*p && (unsigned char)*p <= ' ') p++;
        if (!strcmp(key, "step_index")) { if (*p == '"') p = read_jstr(p, step, 32); else { size_t i = 0; while (isdigit((unsigned char)*p) && i + 1 < 32) step[i++] = *p++; step[i] = '\0'; } }
        else if (!strcmp(key, "type") && *p == '"') p = read_jstr(p, type, 32);
        else if (!strcmp(key, "status") && *p == '"') p = read_jstr(p, st, 32);
        else if (!strcmp(key, "content") && *p == '"') p = read_jstr(p, cnt, ccap);
        else if (!strcmp(key, "tool_calls")) {
            const char *end = skip_jval(p), *q = p + 1; while (q < end - 1 && (unsigned char)*q <= ' ') q++;
            if (*p == '[' && end > p + 2 && *q != ']') { *tcs = p; *tcl = (size_t)(end - p); }
            p = end;
        } else p = skip_jval(p);
    }
}

static BOOL json_get_str(const char *js, size_t len, const char *key, char *out, size_t cap) {
    out[0] = '\0'; char pat[80]; int pl = snprintf(pat, sizeof(pat), "\"%s\"", key);
    for (const char *p = js, *end = js + len; p + pl < end; p++) if (!memcmp(p, pat, (size_t)pl) && (p == js || p[-1] != '\\')) {
        const char *q = p + pl; while (q < end && (unsigned char)*q <= ' ') q++;
        if (q < end && *q == ':') { q++; while (q < end && (unsigned char)*q <= ' ') q++; if (q < end && *q == '"') { read_jstr(q, out, cap); return out[0] != '\0'; } }
    }
    return FALSE;
}

static const char *mem_find(const char *h, size_t hl, const char *n) {
    for (size_t i = 0, nl = strlen(n); nl && hl >= nl && i <= hl - nl; i++) if (!memcmp(h + i, n, nl)) return h + i;
    return NULL;
}

static void clean_utf8(char *out, size_t cap, const char *src, int max_cp) {
    size_t pos = 0; int cps = 0; BOOL sp = TRUE;
    for (const unsigned char *p = (const unsigned char *)src; *p;) {
        if (*p <= ' ') { if (!sp && pos + 1 < cap) { if (cps >= max_cp) break; out[pos++] = ' '; cps++; sp = TRUE; } p++; continue; }
        if (*p == '*' || *p == '`' || *p == '#' || *p == '>') { p++; continue; }
        sp = FALSE; int cl = (*p < 0x80) ? 1 : ((*p & 0xE0) == 0xC0) ? 2 : ((*p & 0xF0) == 0xE0) ? 3 : ((*p & 0xF8) == 0xF0) ? 4 : 0;
        BOOL valid = (cl > 0);
        for (int i = 1; valid && i < cl; i++) if ((p[i] & 0xC0) != 0x80) valid = FALSE;
        if (!valid) { p++; continue; }
        if (cps >= max_cp) { if (pos + 4 < cap) { memcpy(out + pos, "...", 3); pos += 3; } break; }
        if (pos + (size_t)cl < cap) { memcpy(out + pos, p, (size_t)cl); pos += (size_t)cl; }
        p += cl; cps++;
    }
    while (pos && out[pos - 1] == ' ') pos--;
    out[pos] = '\0';
}

static BOOL http_post_json(const WCHAR *pathW, const char *json) {
    HINTERNET hS = WinHttpOpen(L"AiAgentHub/1.0", WINHTTP_ACCESS_TYPE_NO_PROXY, NULL, NULL, 0), hC = NULL, hR = NULL;
    if (!hS) return FALSE;
    WinHttpSetTimeouts(hS, 2500, 2500, 2500, 2500);
    BOOL ok = FALSE;
    if ((hC = WinHttpConnect(hS, g_hostW, g_port, 0)) && (hR = WinHttpOpenRequest(hC, L"POST", pathW, NULL, NULL, NULL, 0))) {
        WCHAR hdr[384]; swprintf(hdr, 384, L"Content-Type: application/json; charset=utf-8\r\nX-Hub-Token: %ls\r\n", g_tokenW);
        DWORD len = (DWORD)strlen(json); ok = WinHttpSendRequest(hR, hdr, (DWORD)-1L, (LPVOID)json, len, len, 0) && WinHttpReceiveResponse(hR, NULL);
    }
    close_wh(hR, hC, hS); return ok;
}

static BOOL cooldown_ok(const char *key, ULONGLONG ms) {
    ULONGLONG now = GetTickCount64(); BOOL allow = TRUE; EnterCriticalSection(&g_cdCs);
    for (int i = 0; i < MAX_CD; i++) if (g_cds[i].key[0] && !strcmp(g_cds[i].key, key)) {
        if (now - g_cds[i].ts < ms) allow = FALSE; else g_cds[i].ts = now;
        LeaveCriticalSection(&g_cdCs); return allow;
    }
    copy_str(g_cds[g_cdIdx].key, 64, key); g_cds[g_cdIdx].ts = now; g_cdIdx = (g_cdIdx + 1) % MAX_CD;
    LeaveCriticalSection(&g_cdCs); return TRUE;
}

static void send_notify(const char *src, const char *kind, const char *title, const char *sum, const char *dk) {
    char es[64], ek[64], et[512], em[1536], ed[128], body[2560]; SYSTEMTIME st; GetSystemTime(&st);
    json_escape(es, sizeof(es), src); json_escape(ek, sizeof(ek), kind); json_escape(et, sizeof(et), title); json_escape(em, sizeof(em), sum); json_escape(ed, sizeof(ed), dk);
    snprintf(body, sizeof(body), "{\"source\":\"%s\",\"kind\":\"%s\",\"title\":\"%s\",\"summary\":\"%s\",\"detail\":\"\",\"project\":\"\",\"dedupe_key\":\"%s\",\"timestamp\":\"%04d-%02d-%02dT%02d:%02d:%02dZ\"}",
             es, ek, et, em, ed, st.wYear, st.wMonth, st.wDay, st.wHour, st.wMinute, st.wSecond);
    log_msg("PUSH source=%s kind=%s ok=%d title=%s", src, kind, http_post_json(L"/api/ai/notify", body) ? 1 : 0, title);
}

static void revoke_pending(SessionSlot *s) {
    if (!s->has_pending) return;
    s->has_pending = FALSE; if (!s->bypass_pushed) return;
    char dk[64], ed[128], body[192]; snprintf(dk, sizeof(dk), "ag_bypass_%s", s->bypass_step);
    json_escape(ed, sizeof(ed), dk); snprintf(body, sizeof(body), "{\"dedupe_key\":\"%s\"}", ed);
    if (http_post_json(L"/api/ai/delete", body)) log_msg("REVOKE dedupe_key=%s", dk);
}

static void process_tx_line(SessionSlot *s, const char *ln) {
    char step[32], type[32], status[32], content[2048]; const char *tc = NULL; size_t tcl = 0;
    parse_tx(ln, step, type, status, content, sizeof(content), &tc, &tcl);
    if (!type[0] && !tc) return;
    if (!strcmp(type, "GENERIC") || !strcmp(type, "USER_INPUT")) { revoke_pending(s); return; }
    if (tc && tcl > 0) {
        BOOL is_q = mem_find(tc, tcl, "ask_question") != NULL, is_p = mem_find(tc, tcl, "ask_custom_permission") != NULL;
        if (is_q || is_p) {
            char raw[256] = {0}, sum[320] = {0}, dk[64];
            if (json_get_str(tc, tcl, "question", raw, sizeof(raw))) clean_utf8(sum, sizeof(sum), raw, 140);
            else if (json_get_str(tc, tcl, "Grant", raw, sizeof(raw))) { char t[256]; clean_utf8(t, sizeof(t), raw, 120); snprintf(sum, sizeof(sum), "权限申请: %s", t); }
            else copy_str(sum, sizeof(sum), "请前往 Antigravity 确认或点击下方批准/拒绝");
            snprintf(dk, sizeof(dk), "ag_tc_%s", step);
            if (cooldown_ok(dk, 3000)) send_notify("antigravity", "approval", is_q ? "Antigravity 有问题等你回答" : "Antigravity 申请授权确认", sum, dk);
        } else {
            const char *bp = mem_find(tc, tcl, "BypassSandbox"); BOOL bp_t = FALSE;
            if (bp) for (const char *q = bp + 13; q < tc + tcl && q < bp + 29; q++) {
                if (*q == 't' && q + 4 <= tc + tcl && !memcmp(q, "true", 4)) { bp_t = TRUE; break; }
                if (*q == 'f' && q + 5 <= tc + tcl && !memcmp(q, "false", 5)) break;
            }
            if (bp_t) {
                char raw[200] = {0}, tmp[200] = {0}; s->has_pending = TRUE; s->bypass_pushed = FALSE; s->bypass_ts = GetTickCount64(); copy_str(s->bypass_step, sizeof(s->bypass_step), step);
                if (json_get_str(tc, tcl, "toolSummary", raw, sizeof(raw))) { clean_utf8(tmp, sizeof(tmp), raw, 120); snprintf(s->bypass_summary, sizeof(s->bypass_summary), "待确认操作: %s", tmp); }
                else copy_str(s->bypass_summary, sizeof(s->bypass_summary), "Antigravity 有外部命令等待你点击允许/拒绝");
            }
        }
    } else if (!strcmp(type, "PLANNER_RESPONSE") && !strcmp(status, "DONE") && content[0]) {
        revoke_pending(s);
        char clean[1200], dk[64]; clean_utf8(clean, sizeof(clean), content, 360); if (!clean[0]) return;
        BOOL ask = strchr(clean, '?') || strstr(clean, "？") || strstr(clean, "请确认") || strstr(clean, "选哪") || strstr(clean, "请选择");
        for (const char *q = clean; *q && !ask; q++) if (!_strnicmp(q, "grill", 5)) ask = TRUE;
        snprintf(dk, sizeof(dk), "ag_done_%s", step);
        if (cooldown_ok(dk, 3000)) send_notify("antigravity", ask ? "approval" : "completed", ask ? "Antigravity 等待你回复" : "Antigravity 已完成当前任务", clean, dk);
    }
}

static void read_tx_file(const WCHAR *pathW, BOOL init_only) {
    HANDLE h = CreateFileW(pathW, GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, NULL, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
    if (h == INVALID_HANDLE_VALUE) return;
    LARGE_INTEGER sz; FILETIME ft; if (!GetFileSizeEx(h, &sz) || !GetFileTime(h, &ft, NULL, NULL)) { CloseHandle(h); return; }
    int free_i = -1, lru_i = 0, hit = -1; ULONGLONG min_t = ULLONG_MAX, now = GetTickCount64();
    for (int i = 0; i < MAX_SESS; i++) {
        if (g_sessions[i].used && !_wcsicmp(g_sessions[i].path, pathW)) { hit = i; break; }
        if (!g_sessions[i].used && free_i < 0) free_i = i;
        if (g_sessions[i].used && !g_sessions[i].has_pending && g_sessions[i].last_tick < min_t) { min_t = g_sessions[i].last_tick; lru_i = i; }
    }
    SessionSlot *s = (hit >= 0) ? &g_sessions[hit] : &g_sessions[(free_i >= 0) ? free_i : lru_i]; ULONGLONG flen = (ULONGLONG)sz.QuadPart;
    if (hit < 0) { memset(s, 0, sizeof(SessionSlot)); s->used = TRUE; wcscpy(s->path, pathW); if (init_only || CompareFileTime(&ft, &g_startFt) < 0) { s->last_tick = now; s->offset = flen; CloseHandle(h); return; } }
    s->last_tick = now; if (flen < s->offset) s->offset = 0;
    if (flen > s->offset) {
        ULONGLONG rem = flen - s->offset; if (rem > 2097152ULL) { s->offset = flen - 2097152ULL; rem = 2097152ULL; }
        LARGE_INTEGER off; off.QuadPart = (LONGLONG)s->offset; SetFilePointerEx(h, off, NULL, FILE_BEGIN);
        char *buf = (char *)malloc((size_t)rem + 1);
        if (buf) {
            DWORD nr = 0, last_nl = 0; BOOL has_nl = FALSE;
            if (ReadFile(h, buf, (DWORD)rem, &nr, NULL) && nr > 0) {
                buf[nr] = '\0'; char *cur = buf;
                for (DWORD i = 0; i < nr; i++) if (buf[i] == '\n') { buf[i] = '\0'; if (i > 0 && buf[i - 1] == '\r') buf[i - 1] = '\0'; if (*cur == '{') process_tx_line(s, cur); cur = buf + i + 1; last_nl = i + 1; has_nl = TRUE; }
                if (has_nl) s->offset += last_nl;
            }
            free(buf);
        }
    }
    CloseHandle(h);
}

static void scan_brain(const WCHAR *rootW, BOOL init_only) {
    WCHAR pat[MAX_PATH], tf[MAX_PATH]; WIN32_FIND_DATAW fd; swprintf(pat, MAX_PATH, L"%ls\\*", rootW);
    HANDLE hf = FindFirstFileW(pat, &fd); if (hf == INVALID_HANDLE_VALUE) return;
    do {
        if ((fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) && fd.cFileName[0] != L'.') { swprintf(tf, MAX_PATH, L"%ls\\%ls\\.system_generated\\logs\\transcript.jsonl", rootW, fd.cFileName); if (existsW(tf, FALSE)) read_tx_file(tf, init_only); }
    } while (FindNextFileW(hf, &fd));
    FindClose(hf);
}

static DWORD WINAPI watcher_thread(LPVOID lp) {
    (void)lp; WCHAR up[MAX_PATH] = {0}, root[MAX_PATH] = {0};
    if (!GetEnvironmentVariableW(L"USERPROFILE", up, MAX_PATH)) return 0;
    swprintf(root, MAX_PATH, L"%ls\\.gemini\\antigravity\\brain", up); while (!existsW(root, TRUE)) Sleep(2000);
    scan_brain(root, TRUE); log_msg("Watcher started (ReadDirectoryChangesW event-driven)");
    HANDLE hDir = CreateFileW(root, FILE_LIST_DIRECTORY, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, NULL, OPEN_EXISTING, FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OVERLAPPED, NULL);
    if (hDir == INVALID_HANDLE_VALUE) { log_msg("CreateFileW brainRoot failed"); return 1; }
    HANDLE hEv = CreateEventW(NULL, TRUE, FALSE, NULL); BYTE buf[16384] __attribute__((aligned(8))); OVERLAPPED ov = {0}; ov.hEvent = hEv;
    DWORD filt = FILE_NOTIFY_CHANGE_SIZE | FILE_NOTIFY_CHANGE_LAST_WRITE | FILE_NOTIFY_CHANGE_FILE_NAME;
    while (ReadDirectoryChangesW(hDir, buf, sizeof(buf), TRUE, filt, NULL, &ov, NULL)) {
        if (WaitForSingleObject(hEv, 500) == WAIT_OBJECT_0) {
            DWORD bytes = 0;
            if (GetOverlappedResult(hDir, &ov, &bytes, FALSE)) {
                if (!bytes) scan_brain(root, FALSE);
                else {
                    WCHAR seen[16][MAX_PATH]; int nseen = 0;
                    for (DWORD off = 0; off + 12 <= bytes;) {
                        FILE_NOTIFY_INFORMATION *fni = (FILE_NOTIFY_INFORMATION *)(buf + off); WCHAR rel[MAX_PATH] = {0}, full[MAX_PATH] = {0};
                        DWORD maxb = bytes - (off + 12), nb = fni->FileNameLength < maxb ? fni->FileNameLength : maxb;
                        DWORD wl = nb / sizeof(WCHAR); if (wl >= MAX_PATH) wl = MAX_PATH - 1;
                        memcpy(rel, fni->FileName, wl * sizeof(WCHAR)); rel[wl] = L'\0';
                        if (wcsstr(rel, L"transcript.jsonl")) swprintf(full, MAX_PATH, L"%ls\\%ls", root, rel);
                        else if (fni->Action == FILE_ACTION_ADDED) { WCHAR *sl = wcschr(rel, L'\\'); if (sl) *sl = L'\0'; swprintf(full, MAX_PATH, L"%ls\\%ls\\.system_generated\\logs\\transcript.jsonl", root, rel); }
                        if (full[0] && existsW(full, FALSE)) {
                            BOOL dup = FALSE; for (int k = 0; k < nseen; k++) if (!_wcsicmp(seen[k], full)) dup = TRUE;
                            if (!dup && nseen < 16) { wcscpy(seen[nseen++], full); read_tx_file(full, FALSE); }
                        }
                        if (!fni->NextEntryOffset || fni->NextEntryOffset > bytes - off) break;
                        off += fni->NextEntryOffset;
                    }
                }
            }
            ResetEvent(hEv); memset(&ov, 0, sizeof(ov)); ov.hEvent = hEv;
        }
        ULONGLONG now = GetTickCount64();
        for (int i = 0; i < MAX_SESS; i++) if (g_sessions[i].used && g_sessions[i].has_pending && !g_sessions[i].bypass_pushed && (now - g_sessions[i].bypass_ts >= 2000ULL)) {
            char dk[64]; g_sessions[i].bypass_pushed = TRUE; snprintf(dk, sizeof(dk), "ag_bypass_%s", g_sessions[i].bypass_step);
            if (cooldown_ok(dk, 3000)) send_notify("antigravity", "approval", "Antigravity 申请授权确认", g_sessions[i].bypass_summary, dk);
        }
    }
    CloseHandle(hEv); CloseHandle(hDir); return 0;
}

static BOOL match_btn(const char *name, const char *act) {
    static const char *const kA[] = {"允许一次","仅允许一次","允许本次","允许","运行","批准","同意","接受","确认","继续","执行","确定","Allow once","Allow","Approve","Run","Accept","Confirm","Proceed","Yes",NULL};
    static const char *const kD[] = {"拒绝","不允许","取消","终止","停止","放弃","Deny","Reject","Decline","Cancel","No","Stop",NULL};
    static const char *const kS[] = {"跳过","忽略","稍后","Skip","Dismiss","Ignore","Later",NULL};
    const char *const *list = !strcmp(act, "approve") ? kA : !strcmp(act, "deny") ? kD : kS;
    for (int i = 0; list[i]; i++) {
        size_t l = strlen(list[i]);
        if (!_strnicmp(name, list[i], l)) { const char *r = name + l; if (!*r || (unsigned char)*r <= ' ' || *r == '(' || *r == '!' || !memcmp(r, "（", 3) || !memcmp(r, "·", 2)) return TRUE; }
    }
    return FALSE;
}

static BOOL CALLBACK enum_ag_win(HWND hwnd, LPARAM lp) {
    struct { HWND hwnds[16]; int count; } *wl = (void *)lp;
    if (!IsWindowVisible(hwnd) || wl->count >= 16) return TRUE;
    DWORD pid = 0; GetWindowThreadProcessId(hwnd, &pid); HANDLE hp = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
    if (hp) {
        WCHAR img[MAX_PATH]; DWORD sz = MAX_PATH;
        if (QueryFullProcessImageNameW(hp, 0, img, &sz)) {
            WCHAR *b = wcsrchr(img, L'\\');
            BOOL trusted = (wcsstr(img, L"\\Programs\\Antigravity\\") != NULL || wcsstr(img, L"\\Program Files") != NULL);
            if (trusted && !_wcsicmp(b ? b + 1 : img, L"Antigravity.exe")) wl->hwnds[wl->count++] = hwnd;
        }
        CloseHandle(hp);
    }
    return TRUE;
}

static BOOL invoke_ag_action(IUIAutomation *uia, const char *src, const char *act) {
    if (_stricmp(src, "antigravity")) { log_msg("BLOCKED unknown source: %s", src); return FALSE; }
    if (strcmp(act, "approve") && strcmp(act, "deny") && strcmp(act, "skip")) { log_msg("BLOCKED invalid action: %s", act); return FALSE; }
    if (!uia) return FALSE;
    struct { HWND hwnds[16]; int count; } wl = {0}; EnumWindows(enum_ag_win, (LPARAM)&wl);
    VARIANT var; VariantInit(&var); var.vt = VT_I4; var.lVal = UIA_ButtonControlTypeId;
    IUIAutomationCondition *cond = NULL; if (FAILED(IUIAutomation_CreatePropertyCondition(uia, UIA_ControlTypePropertyId, var, &cond)) || !cond) return FALSE;
    char tail[1024] = {0}; int tcnt = 0; BOOL done = FALSE;
    for (int w = 0; w < wl.count && !done; w++) {
        IUIAutomationElement *root = NULL; IUIAutomationElementArray *arr = NULL;
        if (SUCCEEDED(IUIAutomation_ElementFromHandle(uia, (UIA_HWND)wl.hwnds[w], &root)) && root && SUCCEEDED(IUIAutomationElement_FindAll(root, TreeScope_Descendants, cond, &arr)) && arr) {
            int len = 0; IUIAutomationElementArray_get_Length(arr, &len);
            for (int i = len - 1; i >= 0 && !done; i--) {
                IUIAutomationElement *btn = NULL; if (FAILED(IUIAutomationElementArray_GetElement(arr, i, &btn)) || !btn) continue;
                BSTR bn = NULL; char u8[192] = {0}; if (SUCCEEDED(IUIAutomationElement_get_CurrentName(btn, &bn)) && bn) { w2u8(bn, u8, sizeof(u8)); SysFreeString(bn); }
                trim_ascii(u8);
                if (u8[0]) {
                    if (tcnt < 20) { if (tcnt++) strncat(tail, " | ", sizeof(tail) - strlen(tail) - 1); strncat(tail, u8, sizeof(tail) - strlen(tail) - 1); }
                    BOOL off = TRUE, en = FALSE; IUIAutomationElement_get_CurrentIsOffscreen(btn, &off); IUIAutomationElement_get_CurrentIsEnabled(btn, &en);
                    if (!off && en && match_btn(u8, act)) {
                        IUIAutomationInvokePattern *inv = NULL; RECT rc = {0};
                        if (SUCCEEDED(IUIAutomationElement_GetCurrentPattern(btn, UIA_InvokePatternId, (IUnknown **)&inv)) && inv) {
                            IUIAutomationInvokePattern_Invoke(inv); IUIAutomationInvokePattern_Release(inv); log_msg("OK UIA invoked [%s] button '%s'", act, u8); done = TRUE;
                        } else if (SUCCEEDED(IUIAutomationElement_get_CurrentBoundingRectangle(btn, &rc)) && rc.right - rc.left > 2 && rc.bottom - rc.top > 2) {
                            SetForegroundWindow(wl.hwnds[w]); Sleep(80); int cx = (rc.left + rc.right) / 2, cy = (rc.top + rc.bottom) / 2; SetCursorPos(cx, cy); Sleep(40);
                            INPUT in = {0}; in.type = INPUT_MOUSE; in.mi.dwFlags = MOUSEEVENTF_LEFTDOWN; SendInput(1, &in, sizeof(in));
                            Sleep(30); in.mi.dwFlags = MOUSEEVENTF_LEFTUP; SendInput(1, &in, sizeof(in)); log_msg("OK CLICKED [%s] button '%s' at (%d,%d)", act, u8, cx, cy); done = TRUE;
                        }
                    }
                }
                IUIAutomationElement_Release(btn);
            }
        }
        if (arr) IUIAutomationElementArray_Release(arr);
        if (root) IUIAutomationElement_Release(root);
    }
    IUIAutomationCondition_Release(cond);
    if (!done) log_msg("NO_MATCHING_BUTTON source=%s action=%s | tailBtns=[%s]", src, act, tail);
    return done;
}

static DWORD WINAPI sse_thread(LPVOID lp) {
    (void)lp; CoInitializeEx(NULL, COINIT_MULTITHREADED);
    IUIAutomation *uia = NULL; CoCreateInstance(&CLSID_CUIAutomation, NULL, CLSCTX_INPROC_SERVER, &IID_IUIAutomation, (void **)&uia);
    log_msg("SSE remote control thread started (uia=%p)", (void *)uia);
    for (;;) {
        HINTERNET hS = WinHttpOpen(L"AiAgentHub/1.0", WINHTTP_ACCESS_TYPE_NO_PROXY, NULL, NULL, 0), hC = NULL, hR = NULL;
        if (hS && (hC = WinHttpConnect(hS, g_hostW, g_port, 0)) && (hR = WinHttpOpenRequest(hC, L"GET", L"/api/ai/events", NULL, NULL, NULL, 0))) {
            WinHttpSetTimeouts(hR, 5000, 5000, 5000, 45000);
            WCHAR hdr[384]; swprintf(hdr, 384, L"Accept: text/event-stream\r\nX-Hub-Token: %ls\r\n", g_tokenW);
            DWORD st = 0, ssz = sizeof(st);
            if (WinHttpSendRequest(hR, hdr, (DWORD)-1L, NULL, 0, 0, 0) && WinHttpReceiveResponse(hR, NULL) &&
                WinHttpQueryHeaders(hR, WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER, NULL, &st, &ssz, NULL) && st == 200) {
                char lbuf[8192], cur_ev[32] = {0}, chunk[2048]; size_t llen = 0;
                for (DWORD avail = 0, rd = 0; WinHttpQueryDataAvailable(hR, &avail) && avail && WinHttpReadData(hR, chunk, avail < sizeof(chunk) ? avail : sizeof(chunk), &rd) && rd;) {
                    for (DWORD i = 0; i < rd; i++) {
                        if (chunk[i] == '\n') {
                            lbuf[llen] = '\0'; if (llen && lbuf[llen - 1] == '\r') lbuf[--llen] = '\0';
                            if (!lbuf[0]) cur_ev[0] = '\0';
                            else if (!strncmp(lbuf, "event:", 6)) { copy_str(cur_ev, sizeof(cur_ev), lbuf + 6); trim_ascii(cur_ev); }
                            else if (!strncmp(lbuf, "data:", 5) && !strcmp(cur_ev, "decided")) {
                                char *d = lbuf + 5; trim_ascii(d); char id[64], src[64], act[32];
                                json_get_str(d, strlen(d), "id", id, sizeof(id)); json_get_str(d, strlen(d), "source", src, sizeof(src)); json_get_str(d, strlen(d), "action", act, sizeof(act));
                                log_msg("SSE decided received: id=%s source=%s action=%s", id, src, act); invoke_ag_action(uia, src, act);
                            }
                            llen = 0;
                        } else if (llen + 1 < sizeof(lbuf)) lbuf[llen++] = chunk[i];
                    }
                }
            }
        }
        close_wh(hR, hC, hS); Sleep(3000);
    }
    return 0;
}

int WINAPI WinMain(HINSTANCE hI, HINSTANCE hP, LPSTR lC, int nS) {
    (void)hI; (void)hP; (void)lC; (void)nS;
    SetProcessDPIAware(); InitializeCriticalSection(&g_logCs); InitializeCriticalSection(&g_cdCs); GetSystemTimeAsFileTime(&g_startFt);
    int argc = 0; LPWSTR *argv = CommandLineToArgvW(GetCommandLineW(), &argc); if (!argv) return 1;
    if (argc >= 2 && (!wcscmp(argv[1], L"--install") || !wcscmp(argv[1], L"--uninstall"))) {
        HKEY hk = NULL; const WCHAR *rk = L"Software\\Microsoft\\Windows\\CurrentVersion\\Run";
        if (!wcscmp(argv[1], L"--install")) {
            WCHAR exe[MAX_PATH], val[MAX_PATH + 16]; GetModuleFileNameW(NULL, exe, MAX_PATH); swprintf(val, MAX_PATH + 16, L"\"%ls\" --daemon", exe);
            if (RegCreateKeyExW(HKEY_CURRENT_USER, rk, 0, NULL, 0, KEY_SET_VALUE, NULL, &hk, NULL) == ERROR_SUCCESS) { RegSetValueExW(hk, L"MyAuNasAiAgentHub", 0, REG_SZ, (const BYTE *)val, (DWORD)((wcslen(val) + 1) * sizeof(WCHAR))); RegCloseKey(hk); }
        } else if (RegOpenKeyExW(HKEY_CURRENT_USER, rk, 0, KEY_SET_VALUE, &hk) == ERROR_SUCCESS) { RegDeleteValueW(hk, L"MyAuNasAiAgentHub"); RegCloseKey(hk); }
        LocalFree(argv); return 0;
    }
    if (!load_config()) { LocalFree(argv); return 1; }
    if (argc >= 6 && !wcscmp(argv[1], L"--notify")) {
        char src[64], kind[32], title[512], sum[1024], dk[128] = {0};
        w2u8(argv[2], src, sizeof(src)); w2u8(argv[3], kind, sizeof(kind)); w2u8(argv[4], title, sizeof(title)); w2u8(argv[5], sum, sizeof(sum));
        if (argc >= 7) w2u8(argv[6], dk, sizeof(dk));
        send_notify(src, kind, title, sum, dk); LocalFree(argv); return 0;
    }
    HANDLE hMx = CreateMutexW(NULL, FALSE, L"Global\\MyAuNasAiAgentHub");
    if (!hMx && GetLastError() == ERROR_ACCESS_DENIED) hMx = CreateMutexW(NULL, FALSE, L"Local\\MyAuNasAiAgentHub");
    if (!hMx || GetLastError() == ERROR_ALREADY_EXISTS) { if (hMx) CloseHandle(hMx); LocalFree(argv); return 0; }
    LocalFree(argv);
    HANDLE th[2] = { CreateThread(NULL, 0, watcher_thread, NULL, 0, NULL), CreateThread(NULL, 0, sse_thread, NULL, 0, NULL) };
    WaitForMultipleObjects(2, th, TRUE, INFINITE); return 0;
}
