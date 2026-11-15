package dev.comfyfluffy.caustica.compat.dh;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Exact DH3.3.0 source adapter. Native color/discard logic remains intact; unlit attachments are separate. */
public final class DhSurfaceShaders {
    public record Sources(String vertex,String fragment) {}
    private DhSurfaceShaders() {}
    public static Sources adapt(byte[] vertex,byte[] fragment) {
        if(!sha(vertex).equals("cdb0176608a8c2587d2bc123cb42b7c907e0a9473d9a1e44b2a192787a8d9179")
                ||!sha(fragment).equals("89e4781896678e2bc83e1f7dcee859727c5cb6bac4ef0b83738d4afaaa6adeaf"))throw new IllegalArgumentException("Unsupported DH terrain shader source identity");
        String vs=new String(vertex,StandardCharsets.UTF_8),fs=new String(fragment,StandardCharsets.UTF_8);
        String declarations="""
                layout(location=8) out vec4 causticaUnlitColor;
                layout(location=9) flat out uint causticaSurfaceTag;
                layout(location=10) out vec2 causticaLightLevels;
                layout(std140) uniform CausticaSurface { vec4 causticaShadeA; vec4 causticaShadeB; };
                """;
        vs=insertBefore(vs,"layout (std140) uniform vertUniqueUniformBlock",declarations);
        String positionAnchor="    vertexWorldPos = vPosition.xyz + (uModelOffset - uCameraPos);";
        if(!vs.contains(positionAnchor))throw new IllegalArgumentException("Missing native world position");
        String water = LodWaterSurface.WATER + "u";
        vs=vs.replace(positionAnchor,"    uint causticaMaterial = (irisMaterial == " + water + " && vColor.a >= 1.0) ? 0u : irisMaterial;\n"
                +"    vec3 causticaPosition = vec3(vPosition);\n"
                +"    if (causticaMaterial == " + water + ") causticaPosition.y -= "+Float.toString(LodWaterSurface.LOWERING)+";\n"
                +"    vertexWorldPos = causticaPosition + (uModelOffset - uCameraPos);");
        String emission="""
                    float shade = irisNormal < 4u ? causticaShadeA[int(irisNormal)] : causticaShadeB[int(min(irisNormal-4u,1u))];
                    vec3 base = clamp(floor(vColor.rgb * 255.0 / max(shade,0.0001) + 0.5) / 255.0,0.0,1.0);
                    causticaUnlitColor = uIsWhiteWorld ? vec4(1.0) : vec4(base,vColor.a);
                    causticaSurfaceTag = causticaMaterial | ((causticaShadeB.z > 0.5 && irisNormal < 6u && irisMaterial < 16u) ? 256u : 0u);
                    causticaLightLevels = vec2(float(lights & 15u), float(lights >> 4u));
                """;
        vs=insertBefore(vs,"    gl_Position = uCombinedMatrix",emission);
        int begin=fs.indexOf("void main()"),open=fs.indexOf('{',begin),close=fs.lastIndexOf('}');
        if(begin<0||open<0||close<open)throw new IllegalArgumentException("Missing native fragment main");
        String body=fs.substring(open+1,close);
        // Minecraft's intermediary compiler renumbers fragment outputs by first use, even with
        // explicit layout locations. Keep this helper local: referencing albedo's global output
        // here would make it attachment0 and silently move the original lit color to attachment1.
        String unlit=body.replace("vertexColor","causticaUnlitColor").replace("fragColor","causticaLocalAlbedo");
        String fragmentDecl="""
                layout(location=8) in vec4 causticaUnlitColor;
                layout(location=9) flat in uint causticaSurfaceTag;
                layout(location=10) in vec2 causticaLightLevels;
                layout(location=1) out vec4 causticaSurfaceAlbedo;
                layout(location=2) out vec4 causticaSurfaceMeta;
                """;
        fs=fs.substring(0,begin)+"vec4 causticaUnlitMain(){ vec4 causticaLocalAlbedo;"+unlit+"\nreturn causticaLocalAlbedo; }\nvoid main(){"+body
                +"\nif ((causticaSurfaceTag & 255u) == " + water + ") causticaSurfaceAlbedo = causticaUnlitColor; else causticaSurfaceAlbedo = causticaUnlitMain();\n"
                +"uvec2 causticaLight = uvec2(clamp(floor(causticaLightLevels + 0.5), 0.0, 15.0));\n"
                +"uint causticaPackedLight = causticaLight.x | (causticaLight.y << 4u);\n"
                +"causticaSurfaceMeta=vec4(float(vNormalIndex)/255.0,float(causticaSurfaceTag&255u)/255.0,(causticaSurfaceTag&256u)!=0u?192.0/255.0:0.0,float(causticaPackedLight)/255.0);\n}\n";
        fs=insertBefore(fs,"layout (std140) uniform fragUniformBlock",fragmentDecl);
        return new Sources(vs,fs);
    }
    private static String insertBefore(String source,String anchor,String text){
        int i=source.indexOf(anchor);if(i<0||source.indexOf(anchor,i+1)>=0)throw new IllegalArgumentException("Ambiguous native shader anchor: "+anchor);
        return source.substring(0,i)+text+source.substring(i);
    }
    private static String sha(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(Exception failure){throw new IllegalStateException(failure);}}
}
