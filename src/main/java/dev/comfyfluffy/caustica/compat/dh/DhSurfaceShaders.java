package dev.comfyfluffy.caustica.compat.dh;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Exact DH3.3.0 source adapter. Native color/discard logic remains intact; unlit attachments are separate. */
public final class DhSurfaceShaders {
    public record Sources(String vertex,String fragment) {}
    private DhSurfaceShaders() {}
    public static Sources adapt(byte[] vertex,byte[] fragment) {
        return adapt(nativeSources(vertex, fragment));
    }

    static Sources nativeSources(byte[] vertex, byte[] fragment) {
        if(!sha(vertex).equals("cdb0176608a8c2587d2bc123cb42b7c907e0a9473d9a1e44b2a192787a8d9179")
                ||!sha(fragment).equals("89e4781896678e2bc83e1f7dcee859727c5cb6bac4ef0b83738d4afaaa6adeaf"))throw new IllegalArgumentException("Unsupported DH terrain shader source identity");
        return new Sources(new String(vertex, StandardCharsets.UTF_8), new String(fragment, StandardCharsets.UTF_8));
    }

    static Sources adapt(Sources nativeShaders) {
        return adaptSurface(nativeShaders, false);
    }

    /** Dedicated RT path: emits unlit albedo at location 0 and metadata at location 1 without uLightMap or lit fragColor. */
    static Sources adaptRtOnly(Sources nativeShaders) {
        return adaptSurface(nativeShaders, true);
    }

    /** Optional ITRP-style fast material: uses DH vertex colors + procedural noise without sampling uBlockAtlas. */
    static Sources fastMaterial(Sources adapted, boolean rtOnly) {
        String vs = adapted.vertex().replace("\r\n", "\n");
        vs = replaceOne(vs, "layout(location = 3) out vec3 vBlockPos;\n", "");
        vs = replaceOne(vs, "layout(location = 5) flat out uint vTextureTileId;\n", "");
        vs = replaceOne(vs, "    vBlockPos = vec3(vPosition.xyz);\n", "");
        vs = replaceOne(vs, "    vTextureTileId = textureTile;\n", "");

        String fs = adapted.fragment().replace("\r\n", "\n");
        fs = replaceOne(fs, "layout(location = 3) in vec3 vBlockPos;\n", "");
        fs = replaceOne(fs, "layout(location = 5) flat in uint vTextureTileId;\n", "");
        fs = replaceOne(fs, "uniform sampler2D uBlockAtlas;\n", "");
        int faceStart = fs.indexOf("vec2 blockFaceUv()");
        int noiseStart = fs.indexOf("vec3 causticaShadeNoise(");
        if (faceStart < 0 || noiseStart < 0 || noiseStart <= faceStart) {
            throw new IllegalArgumentException("Unexpected adapted fragment layout for fast material");
        }
        fs = fs.substring(0, faceStart) + fs.substring(noiseStart);
        String atlasAnchor = rtOnly
                ? "    if (!causticaIsWater && vTextureTileId != 0u)"
                : "    if (vTextureTileId != 0u)";
        int atlasStart = fs.indexOf(atlasAnchor);
        int viewDistStart = fs.indexOf("    float viewDist = length(vertexWorldPos);");
        if (atlasStart < 0 || viewDistStart <= atlasStart || fs.indexOf(atlasAnchor, atlasStart + 1) >= 0) {
            throw new IllegalArgumentException("Unexpected atlas block layout for fast material");
        }
        fs = fs.substring(0, atlasStart) + fs.substring(viewDistStart);
        if (rtOnly) {
            fs = replaceOne(fs, "if (!causticaIsWater && uNoiseEnabled && vTextureTileId == 0u)",
                    "if (!causticaIsWater && uNoiseEnabled)");
        } else {
            fs = replaceOne(fs, "if (uNoiseEnabled && vTextureTileId == 0u)",
                    "if (uNoiseEnabled)");
        }
        return new Sources(vs, fs);
    }

    private static Sources adaptSurface(Sources nativeShaders, boolean rtOnly) {
        String vs = nativeShaders.vertex().replace("\r\n", "\n");
        String fs = nativeShaders.fragment().replace("\r\n", "\n");
        String declarations = """
                layout(location=8) out vec4 causticaUnlitColor;
                layout(location=9) flat out uint causticaSurfaceTag;
                layout(location=10) out vec2 causticaLightLevels;
                layout(std140) uniform CausticaSurface { vec4 causticaShadeA; vec4 causticaShadeB; };
                """;
        vs = insertBefore(vs, "layout (std140) uniform vertUniqueUniformBlock", declarations);
        String positionAnchor = "    vertexWorldPos = vPosition.xyz + (uModelOffset - uCameraPos);";
        if (!vs.contains(positionAnchor)) throw new IllegalArgumentException("Missing native world position");
        String water = LodWaterSurface.WATER + "u";
        vs = vs.replace(positionAnchor, "    uint causticaMaterial = (irisMaterial == " + water + " && vColor.a >= 1.0) ? 0u : irisMaterial;\n"
                + "    vec3 causticaPosition = vec3(vPosition);\n"
                + "    if (causticaMaterial == " + water + ") causticaPosition.y -= " + Float.toString(LodWaterSurface.LOWERING) + ";\n"
                + "    vertexWorldPos = causticaPosition + (uModelOffset - uCameraPos);");
        String emission = """
                    float shade = irisNormal < 4u ? causticaShadeA[int(irisNormal)] : causticaShadeB[int(min(irisNormal-4u,1u))];
                    vec3 base = clamp(floor(vColor.rgb * 255.0 / max(shade,0.0001) + 0.5) / 255.0,0.0,1.0);
                    causticaUnlitColor = uIsWhiteWorld ? vec4(1.0) : vec4(base,vColor.a);
                    causticaSurfaceTag = causticaMaterial | ((causticaShadeB.z > 0.5 && irisNormal < 6u && irisMaterial < 16u) ? 256u : 0u);
                    causticaLightLevels = vec2(float(lights & 15u), float(lights >> 4u));
                """;
        vs = insertBefore(vs, "    gl_Position = uCombinedMatrix", emission);
        if (rtOnly) {
            vs = replaceOne(vs, "layout(location = 1) out vec4 vertexColor;\n", "");
            vs = replaceOne(vs, "uniform sampler2D uLightMap;\n\n", "");
            int skyStart = vs.indexOf("    float skyLight =");
            int shadeStart = vs.indexOf("    float shade =");
            if (skyStart < 0 || shadeStart <= skyStart || !vs.substring(skyStart, shadeStart).contains("uLightMap")) {
                throw new IllegalArgumentException("Unexpected native vertex lightmap block");
            }
            vs = vs.substring(0, skyStart) + vs.substring(shadeStart);
        }

        int begin = fs.indexOf("void main()"), open = fs.indexOf('{', begin), close = fs.lastIndexOf('}');
        if (begin < 0 || open < 0 || close < open) throw new IllegalArgumentException("Missing native fragment main");
        // Verify expected native fragment helpers exist before replacing main() with a shared-compute body.
        if (!fs.contains("texture(uBlockAtlas, uv)") || !fs.contains("bayerMatrix4x4(gl_FragCoord.xy)") || !fs.contains("applyNoise(fragColor, viewDist)"))
            throw new IllegalArgumentException("Unexpected native fragment body");
        // Minecraft's intermediary compiler renumbers fragment outputs by first use, even with explicit layout locations.
        String fragmentDecl = rtOnly
                ? """
                    layout(location=8) in vec4 causticaUnlitColor;
                    layout(location=9) flat in uint causticaSurfaceTag;
                    layout(location=10) in vec2 causticaLightLevels;
                    layout(location=0) out vec4 causticaSurfaceAlbedo;
                    layout(location=1) out vec4 causticaSurfaceMeta;
                    """
                : """
                    layout(location=8) in vec4 causticaUnlitColor;
                    layout(location=9) flat in uint causticaSurfaceTag;
                    layout(location=10) in vec2 causticaLightLevels;
                    layout(location=1) out vec4 causticaSurfaceAlbedo;
                    layout(location=2) out vec4 causticaSurfaceMeta;
                    """;
        String noiseHelper = """
                vec3 causticaShadeNoise(vec4 col, float randUnit, bool hasDropoff, float distF) {
                    float noiseAmplification = uNoiseIntensity;
                    float lum = (col.r + col.g + col.b) / 3.0;
                    noiseAmplification = (1.0 - pow(lum * 2.0 - 1.0, 2.0)) * noiseAmplification;
                    noiseAmplification *= col.a;
                    float randomValue = randUnit * 2.0 * noiseAmplification - noiseAmplification;
                    vec3 newCol = clamp(col.rgb + (1.0 - col.rgb) * randomValue, 0.0, 1.0);
                    return hasDropoff ? mix(newCol, col.rgb, distF) : newCol;
                }
                """;
        String body = rtOnly
                ? """
                void main() {
                    vec4 causticaLocalAlbedo = causticaUnlitColor;
                    bool causticaIsWater = (causticaSurfaceTag & 255u) == %s;

                    if (!causticaIsWater && vTextureTileId != 0u) {
                        ivec2 atlasSize = textureSize(uBlockAtlas, 0);
                        vec2 tileOrigin = vec2(float(vTextureTileId %% 256u), float(vTextureTileId / 256u)) * 16.0;
                        vec2 uv = (tileOrigin + blockFaceUv() * 16.0) / vec2(atlasSize);
                        vec4 tile = texture(uBlockAtlas, uv);

                        vec3 causticaClamped = clamp(causticaLocalAlbedo.rgb * (tile.rgb * 2.0), 0.0, 1.0);
                        causticaLocalAlbedo.rgb = mix(causticaLocalAlbedo.rgb, causticaClamped, tile.a);
                    }

                    float viewDist = length(vertexWorldPos);
                    if (uDitherDhRendering) {
                        float worldNoise = bayerMatrix4x4(gl_FragCoord.xy) + 0.001;
                        float fadeStep = smoothstep(uClipDistance, uClipDistance * 1.5, viewDist);
                        if (fadeStep <= worldNoise) {
                            discard;
                        }
                    } else if (viewDist < uClipDistance && uClipDistance > 0.0) {
                        discard;
                    }

                    if (!causticaIsWater && uNoiseEnabled && vTextureTileId == 0u) {
                        vec3 vertexNormal = normalize(cross(dFdy(vPos.xyz), dFdx(vPos.xyz)));
                        vec3 fixedVPos = vPos.xyz + vertexNormal * 0.001;
                        float randUnit = rand(quantize(fixedVPos, uNoiseSteps));
                        bool hasDropoff = uNoiseDropoff != 0;
                        float distF = hasDropoff ? min(viewDist / uNoiseDropoff, 1.0) : 0.0;
                        causticaLocalAlbedo.rgb = causticaShadeNoise(causticaLocalAlbedo, randUnit, hasDropoff, distF);
                    }

                    causticaSurfaceAlbedo = causticaLocalAlbedo;
                    uvec2 causticaLight = uvec2(clamp(floor(causticaLightLevels + 0.5), 0.0, 15.0));
                    uint causticaPackedLight = causticaLight.x | (causticaLight.y << 4u);
                    causticaSurfaceMeta = vec4(float(vNormalIndex)/255.0, float(causticaSurfaceTag&255u)/255.0, (causticaSurfaceTag&256u)!=0u?192.0/255.0:0.0, float(causticaPackedLight)/255.0);
                }
                """.formatted(water)
                : """
                void main() {
                    fragColor = vertexColor;
                    vec4 causticaLocalAlbedo = causticaUnlitColor;
                    bool causticaIsWater = (causticaSurfaceTag & 255u) == %s;

                    if (vTextureTileId != 0u) {
                        ivec2 atlasSize = textureSize(uBlockAtlas, 0);
                        vec2 tileOrigin = vec2(float(vTextureTileId %% 256u), float(vTextureTileId / 256u)) * 16.0;
                        vec2 uv = (tileOrigin + blockFaceUv() * 16.0) / vec2(atlasSize);
                        vec4 tile = texture(uBlockAtlas, uv);

                        vec3 clampedColor = clamp(fragColor.rgb * (tile.rgb * 2.0), 0.0, 1.0);
                        fragColor.rgb = mix(fragColor.rgb, clampedColor, tile.a);
                        if (!causticaIsWater) {
                            vec3 causticaClamped = clamp(causticaLocalAlbedo.rgb * (tile.rgb * 2.0), 0.0, 1.0);
                            causticaLocalAlbedo.rgb = mix(causticaLocalAlbedo.rgb, causticaClamped, tile.a);
                        }
                    }

                    float viewDist = length(vertexWorldPos);
                    if (uDitherDhRendering) {
                        float worldNoise = bayerMatrix4x4(gl_FragCoord.xy) + 0.001;
                        float fadeStep = smoothstep(uClipDistance, uClipDistance * 1.5, viewDist);
                        if (fadeStep <= worldNoise) {
                            discard;
                        }
                    } else if (viewDist < uClipDistance && uClipDistance > 0.0) {
                        discard;
                    }

                    if (uNoiseEnabled && vTextureTileId == 0u) {
                        vec3 vertexNormal = normalize(cross(dFdy(vPos.xyz), dFdx(vPos.xyz)));
                        vec3 fixedVPos = vPos.xyz + vertexNormal * 0.001;
                        float randUnit = rand(quantize(fixedVPos, uNoiseSteps));
                        bool hasDropoff = uNoiseDropoff != 0;
                        float distF = hasDropoff ? min(viewDist / uNoiseDropoff, 1.0) : 0.0;
                        fragColor.rgb = causticaShadeNoise(fragColor, randUnit, hasDropoff, distF);
                        if (!causticaIsWater) {
                            causticaLocalAlbedo.rgb = causticaShadeNoise(causticaLocalAlbedo, randUnit, hasDropoff, distF);
                        }
                    }

                    causticaSurfaceAlbedo = causticaLocalAlbedo;
                    uvec2 causticaLight = uvec2(clamp(floor(causticaLightLevels + 0.5), 0.0, 15.0));
                    uint causticaPackedLight = causticaLight.x | (causticaLight.y << 4u);
                    causticaSurfaceMeta = vec4(float(vNormalIndex)/255.0, float(causticaSurfaceTag&255u)/255.0, (causticaSurfaceTag&256u)!=0u?192.0/255.0:0.0, float(causticaPackedLight)/255.0);
                }
                """.formatted(water);
        fs = fs.substring(0, begin) + noiseHelper + body;
        fs = insertBefore(fs, "layout (std140) uniform fragUniformBlock", fragmentDecl);
        if (rtOnly) {
            fs = replaceOne(fs, "layout(location = 1) in vec4 vertexColor;\n", "");
            fs = replaceOne(fs, "layout(location = 0) out vec4 fragColor;\n\n", "");
        }
        return new Sources(vs, fs);
    }

    /** The pinned terrain inputs carry an unsigned byte normal and unsigned short tile ID. */
    static Sources packOpaque(Sources shaders) {
        String vertex = packDeclarations(shaders.vertex(), "out");
        vertex = replaceOne(vertex, "    vBlockPos = vec3(vPosition.xyz);\n", "");
        vertex = replaceOne(vertex, "    vNormalIndex = uint(irisNormal);\n    vTextureTileId = textureTile;",
                "    packedNormalAndTile = irisNormal | (textureTile << 8u);");

        String fragment = packDeclarations(shaders.fragment(), "in");
        fragment = replaceOne(fragment, "fract(vBlockPos)", "fract(vPos)")
                .replaceAll("\\bvNormalIndex\\b", "(packedNormalAndTile & 255u)")
                .replaceAll("\\bvTextureTileId\\b", "(packedNormalAndTile >> 8u)");
        return new Sources(vertex, fragment);
    }

    private static String packDeclarations(String source, String direction) {
        source = source.replace("\r\n", "\n");
        source = replaceOne(source, "layout(location = 3) " + direction + " vec3 vBlockPos;", "");
        source = replaceOne(source, "layout(location = 4) flat " + direction + " uint vNormalIndex;",
                "layout(location = 4) flat " + direction + " uint packedNormalAndTile;");
        return replaceOne(source, "layout(location = 5) flat " + direction + " uint vTextureTileId;", "");
    }

    private static String replaceOne(String source, String anchor, String replacement) {
        int start = source.indexOf(anchor);
        if (start < 0 || source.indexOf(anchor, start + 1) >= 0) {
            throw new IllegalArgumentException("Unexpected native shader declaration: " + anchor);
        }
        return source.substring(0, start) + replacement + source.substring(start + anchor.length());
    }

    private static String insertBefore(String source,String anchor,String text){
        int i=source.indexOf(anchor);if(i<0||source.indexOf(anchor,i+1)>=0)throw new IllegalArgumentException("Ambiguous native shader anchor: "+anchor);
        return source.substring(0,i)+text+source.substring(i);
    }
    private static String sha(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(Exception failure){throw new IllegalStateException(failure);}}
}
