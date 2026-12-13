// Clean-room OpenCL 3D RGB colored light flood-fill propagation kernel for Living Horizons: Lux.
// Runs on a background OpenCL queue with zero GL/render-thread contention.

inline int idx3(int x, int y, int z, int sx, int sy, int sz) {
    return (y * sz + z) * sx + x;
}

__kernel void lhlux_propagate_rgb(
        __global const uchar* srcRgb,
        __global const uchar* opacity,
        __global uchar* dstRgb,
        const int sx,
        const int sy,
        const int sz) {
    int gid = get_global_id(0);
    int total = sx * sy * sz;
    if (gid >= total) return;

    int x = gid % sx;
    int z = (gid / sx) % sz;
    int y = gid / (sx * sz);

    int base = gid * 3;
    int op = (int)opacity[gid];
    if (op >= 15) {
        dstRgb[base] = srcRgb[base];
        dstRgb[base + 1] = srcRgb[base + 1];
        dstRgb[base + 2] = srcRgb[base + 2];
        return;
    }

    int atten = max(1, op + 1);
    int r = (int)srcRgb[base];
    int g = (int)srcRgb[base + 1];
    int b = (int)srcRgb[base + 2];

    const int dx[6] = { -1, 1, 0, 0, 0, 0 };
    const int dy[6] = { 0, 0, -1, 1, 0, 0 };
    const int dz[6] = { 0, 0, 0, 0, -1, 1 };

    for (int i = 0; i < 6; i++) {
        int nx = x + dx[i];
        int ny = y + dy[i];
        int nz = z + dz[i];
        if (nx < 0 || ny < 0 || nz < 0 || nx >= sx || ny >= sy || nz >= sz) continue;
        int nBase = idx3(nx, ny, nz, sx, sy, sz) * 3;
        r = max(r, (int)srcRgb[nBase] - atten);
        g = max(g, (int)srcRgb[nBase + 1] - atten);
        b = max(b, (int)srcRgb[nBase + 2] - atten);
    }

    dstRgb[base] = (uchar)clamp(r, 0, 15);
    dstRgb[base + 1] = (uchar)clamp(g, 0, 15);
    dstRgb[base + 2] = (uchar)clamp(b, 0, 15);
}
