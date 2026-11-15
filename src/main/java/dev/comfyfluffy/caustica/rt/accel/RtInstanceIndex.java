package dev.comfyfluffy.caustica.rt.accel;

/** The shader reserves the upper two of Vulkan's 24 custom-index bits for geometry kind. */
public final class RtInstanceIndex {
    public static final int INDEX_MASK=0x3fffff;
    private RtInstanceIndex() {}
    public static int checked(int kind,int index){
        if((kind&~0xc00000)!=0||index<0||index>INDEX_MASK)throw new IllegalArgumentException("RT instance kind/index out of range");
        return kind|index;
    }
}
