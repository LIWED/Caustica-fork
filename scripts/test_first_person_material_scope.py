"""Execute the actual held-ItemStack wrapper and collector state setter.

Inert item adapters check that an emitting block, a non-block item, an authored
block-state override, nested scopes and exceptions do not leak between hands.
GPU material texels and actual Minecraft mixin application need client acceptance.
"""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]


def method_body(path, signature):
    source = path.read_text(encoding='utf-8')
    opening = source.index('{', source.index(signature))
    depth = 1
    end = opening + 1
    while depth:
        depth += (source[end] == '{') - (source[end] == '}')
        end += 1
    return source[opening + 1:end - 1]


wrapper = method_body(root / 'src/main/java/dev/comfyfluffy/caustica/mixin/ItemInHandRendererMixin.java',
                      'private void caustica$retainItemMaterial(')
setter = method_body(root / 'src/main/java/dev/comfyfluffy/caustica/rt/entity/RtEntityCollector.java',
                     'public BlockState itemState(')
source = r'''
class HandMaterialFixture {
    static class LivingEntity {}
    enum ItemDisplayContext {
        FIRST_PERSON_RIGHT_HAND, FIRST_PERSON_LEFT_HAND, THIRD_PERSON_RIGHT_HAND, FIXED, GROUND;
        boolean firstPerson(){return this==FIRST_PERSON_RIGHT_HAND||this==FIRST_PERSON_LEFT_HAND;}
    }
    static class PoseStack {}
    interface SubmitNodeCollector {}
    interface Operation<T> { T call(Object... arguments); }
    static class BlockState { int emission; BlockState(int emission) { this.emission=emission; } }
    static class Block { BlockState state; Block(BlockState state){this.state=state;}
        BlockState defaultBlockState(){return state;} }
    static class BlockItem { Block block; BlockItem(int emission){block=new Block(new BlockState(emission));}
        Block getBlock(){return block;} }
    static class DataComponents { static final Object BLOCK_STATE=new Object(); }
    static class BlockItemStateProperties {
        static final BlockItemStateProperties EMPTY=new BlockItemStateProperties(-1);
        int override; BlockItemStateProperties(int value){override=value;}
        BlockState apply(BlockState state){return override<0?state:new BlockState(override);}
    }
    static class ItemStack {
        Object item; BlockItemStateProperties properties=BlockItemStateProperties.EMPTY;
        ItemStack(Object item){this.item=item;} Object getItem(){return item;}
        BlockItemStateProperties getOrDefault(Object key,BlockItemStateProperties fallback){return properties;}
    }
    static class RtEntityCollector implements SubmitNodeCollector {
        BlockState itemState;
        BlockState itemState(BlockState state){ SETTER_BODY }
    }
    void route(LivingEntity owner,ItemStack stack,ItemDisplayContext context,PoseStack pose,
               SubmitNodeCollector nodes,int light,Operation<Void> original){ WRAPPER_BODY }
    static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        var seam=new HandMaterialFixture();var collector=new RtEntityCollector();
        var lantern=new ItemStack(new BlockItem(15));
        seam.route(null,lantern,ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,null,collector,0,ignored->{
            require(collector.itemState!=null&&collector.itemState.emission==15,"sea lantern lost emitting state");return null;});
        require(collector.itemState==null,"first hand leaked block state");
        seam.route(null,new ItemStack(new Object()),ItemDisplayContext.FIRST_PERSON_LEFT_HAND,null,collector,0,ignored->{
            require(collector.itemState==null,"non-block second hand inherits lantern emission");return null;});
        var authored=new ItemStack(new BlockItem(0));authored.properties=new BlockItemStateProperties(15);
        seam.route(null,authored,ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,null,collector,0,ignored->{
            require(collector.itemState.emission==15,"authored block-state component ignored");return null;});
        BlockState nested=new BlockState(7);collector.itemState(nested);
        try{seam.route(null,lantern,ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,null,collector,0,ignored->{throw new IllegalStateException();});}
        catch(IllegalStateException expected){}
        require(collector.itemState==nested,"exception did not restore nested item state");
        collector.itemState(null);
        for(var context:new ItemDisplayContext[]{ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,ItemDisplayContext.FIXED,ItemDisplayContext.GROUND}){
            seam.route(null,lantern,context,null,collector,0,ignored->{
                require(collector.itemState==null,"REGRESSION: first-person fix changes world-item emission/material in "+context);return null;});
        }
        int[] calls={0};seam.route(null,lantern,ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,null,new SubmitNodeCollector(){},0,ignored->{calls[0]++;return null;});
        require(calls[0]==1,"vanilla renderer was altered by RT metadata hook");
        System.out.println("production item material scope: first-person emission retained; both hands/exceptions isolated; world-item contexts and vanilla unchanged");
    }
}
'''.replace('SETTER_BODY', setter).replace('WRAPPER_BODY', wrapper)
java = Path(r'D:\program\java25\bin')
with tempfile.TemporaryDirectory(prefix='caustica-hand-material-') as temporary:
    folder = Path(temporary)
    (folder / 'HandMaterialFixture.java').write_text(source, encoding='utf-8')
    subprocess.run([str(java / 'javac.exe'), str(folder / 'HandMaterialFixture.java')], check=True)
    subprocess.run([str(java / 'java.exe'), '-cp', str(folder), 'HandMaterialFixture'], check=True)
