package dev.allotrope.render.instances;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Specialize only the exact 26.4 entity input stage. */
final class BoxShader {
    private static final String SHA256 = "17d9e367130a9e7350487fb476e2ccf90e0e43dda46361cb29d445c5e8aa2f93";

    private BoxShader() {
    }

    static String specialize(String original, boolean sodium) {
        if (original == null) return null;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(original.getBytes(StandardCharsets.UTF_8));
            if (!SHA256.equals(HexFormat.of().formatHex(hash))) return null;
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
        int start = original.indexOf("layout(location = 0) in");
        int end = original.indexOf(";", original.indexOf("in vec3 Normal;")) + 1;
        int body = original.indexOf("void main() {") + "void main() {".length();
        String order = sodium ? "#define ALLOTROPE_EAST_FIRST\n" : "";
        return original.substring(0, start) + order + ATTRIBUTES + original.substring(end, body) + DECODE
                + original.substring(body).replaceAll("\\bPosition\\b", "boxPosition");
    }

    private static final String ATTRIBUTES = """
            layout(location = 0) in vec3 Position;
            layout(location = 1) in vec3 P1;
            layout(location = 2) in vec3 P2;
            layout(location = 3) in vec3 P3;
            layout(location = 4) in vec3 P4;
            layout(location = 5) in vec3 P5;
            layout(location = 6) in vec3 P6;
            layout(location = 7) in vec3 P7;
            layout(location = 8) in vec4 U;
            layout(location = 9) in vec4 UV;
            layout(location = 10) in vec2 VFlip;
            layout(location = 11) in vec3 NX;
            layout(location = 12) in vec3 NY;
            layout(location = 13) in vec3 NZ;
            layout(location = 14) in vec4 Color;
            layout(location = 15) in ivec4 Lights;
            """;

    private static final String DECODE = """
            const int corners[24] = int[24](5,4,0,1, 3,2,6,7, 0,4,6,2, 1,0,2,3, 5,1,3,7, 4,5,7,6);
            bool flip = VFlip.y != 0.0;
            int id = clamp(gl_VertexIndex, 0, 23) ^ (flip ? 3 : 0);
            int face = id >> 2;
            #ifdef ALLOTROPE_EAST_FIRST
            // Sodium swaps the two X faces. Draw order matters on zero-thickness boxes.
            if (face == 2 || face == 4) {
                face = 6 - face;
                id = 4 * face + (id & 3);
            }
            #endif
            int corner = corners[id];
            vec3 points[8] = vec3[8](Position, P1, P2, P3, P4, P5, P6, P7);
            vec3 boxPosition = points[corner];
            vec3 xNormal = flip ? -NX : NX;
            vec3 normals[6] = vec3[6](-NY, NY, -xNormal, -NZ, xNormal, NZ);
            vec3 Normal = normals[face];
            vec2 ranges[6] = vec2[6](U.yz, U.zw, U.xy, U.yz, vec2(U.z, UV.x), UV.xy);
            vec2 us = ranges[face];
            vec2 vs = face == 0 ? UV.zw : face == 1 ? UV.wz : vec2(UV.w, VFlip.x);
            int slot = id & 3;
            vec2 UV0 = vec2(slot == 0 || slot == 3 ? us.y : us.x, slot < 2 ? vs.x : vs.y);
            ivec2 UV1 = Lights.xy;
            ivec2 UV2 = Lights.zw;
            """;
}
