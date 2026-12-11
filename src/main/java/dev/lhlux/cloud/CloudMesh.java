package dev.lhlux.cloud;

/** Terrain-style shell mesh. Border lookups use a one-cell apron, not tile-local noise. */
final class CloudMesh {
    interface Sink {
        void vertex(float x, float y, float z, int light);
    }

    static void emit(CloudShape.Style style, int layer, int tileX, int tileZ,
                     int cell, float coverage, Sink sink) {
        int n = CloudShape.TILE;
        var columns = new CloudShape.Column[n + 2][n + 2];
        for (int x = -1; x <= n; x++) {
            for (int z = -1; z <= n; z++) {
                columns[x + 1][z + 1] = CloudShape.sample(style, layer,
                        (tileX * (double) n + x + .5) * cell,
                        (tileZ * (double) n + z + .5) * cell, coverage);
            }
        }
        for (int x = 0; x < n; x++) {
            for (int z = 0; z < n; z++) {
                var column = columns[x + 1][z + 1];
                if (column.base() == column.top()) continue;
                int x0 = x * cell, x1 = x0 + cell, z0 = z * cell, z1 = z0 + cell;
                int y0 = column.base() * CloudShape.STEP_Y, y1 = column.top() * CloudShape.STEP_Y;
                quad(sink, 255, x0,y1,z0, x0,y1,z1, x1,y1,z1, x1,y1,z0);
                quad(sink, 76, x0,y0,z0, x1,y0,z0, x1,y0,z1, x0,y0,z1);
                for (int face = 0; face < 4; face++) {
                    var neighbour = switch (face) {
                        case 0 -> columns[x][z + 1];
                        case 1 -> columns[x + 2][z + 1];
                        case 2 -> columns[x + 1][z];
                        default -> columns[x + 1][z + 2];
                    };
                    int y = column.base();
                    while (y < column.top()) {
                        if (neighbour.contains(y)) { y++; continue; }
                        int from = y++ * CloudShape.STEP_Y;
                        while (y < column.top() && !neighbour.contains(y)) y++;
                        int to = y * CloudShape.STEP_Y;
                        switch (face) {
                            case 0 -> quad(sink, 160, x0,from,z0, x0,from,z1, x0,to,z1, x0,to,z0);
                            case 1 -> quad(sink, 187, x1,from,z1, x1,from,z0, x1,to,z0, x1,to,z1);
                            case 2 -> quad(sink, 143, x1,from,z0, x0,from,z0, x0,to,z0, x1,to,z0);
                            default -> quad(sink, 207, x0,from,z1, x1,from,z1, x1,to,z1, x0,to,z1);
                        }
                    }
                }
            }
        }
    }

    private static void quad(Sink sink, int light, int ax, int ay, int az, int bx, int by, int bz,
                             int cx, int cy, int cz, int dx, int dy, int dz) {
        sink.vertex(ax, ay, az, light);
        sink.vertex(bx, by, bz, light);
        sink.vertex(cx, cy, cz, light);
        sink.vertex(dx, dy, dz, light);
    }

    private CloudMesh() {}
}
