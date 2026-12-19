package dev.comfyfluffy.caustica.compat.dh;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class DhSurfaceShadeTest {
    static final float[] SHADE={.5f,1,.8f,.8f,.6f,.6f};
    private static DhSurfaceShade.Ticket ticket(long pos,Object owner){return ticket(pos,owner,SHADE);}
    private static DhSurfaceShade.Ticket ticket(long pos,Object owner,float[] values){DhSurfaceShade.begin(pos,owner);for(int i=0;i<6;i++)DhSurfaceShade.shade(i,values[i]);return DhSurfaceShade.finish(pos,owner);}
    @Test void generationMetadataWorksWithoutAnEnabledRawProvider(){
        Object owner=new Object(),container=new Object(),uniform=new Object();
        DhSurfaceShade.completed(ticket(1,owner),CompletableFuture.completedFuture(container));DhSurfaceShade.uniform(uniform,container);
        assertTrue(DhSurfaceShade.matches(owner,uniform,SHADE));assertFalse(DhSurfaceShade.matches(new Object(),uniform,SHADE));
    }
    @Test void olderAndClosedCallbacksCannotRestoreMetadata(){
        Object owner=new Object(),container=new Object(),uniform=new Object();float[] freshShade={1,1,1,1,1,1};var old=ticket(1,owner);var fresh=ticket(1,owner,freshShade);
        var future=new CompletableFuture<Object>();DhSurfaceShade.completed(old,future);future.complete(container);DhSurfaceShade.uniform(uniform,container);
        DhSurfaceShade.completed(fresh,CompletableFuture.completedFuture(container));DhSurfaceShade.completed(old,CompletableFuture.completedFuture(container));
        assertTrue(DhSurfaceShade.matches(owner,uniform,freshShade));assertFalse(DhSurfaceShade.matches(owner,uniform,SHADE));DhSurfaceShade.closed(container);
        DhSurfaceShade.completed(fresh,CompletableFuture.completedFuture(container));assertFalse(DhSurfaceShade.matches(owner,uniform,freshShade));
    }
    @Test void unknownConflictingAndWrongScopeShadeNeverGuesses(){
        Object owner=new Object();DhSurfaceShade.begin(1,owner);DhSurfaceShade.shade(0,.5f);assertNull(DhSurfaceShade.finish(1,owner));
        DhSurfaceShade.begin(2,owner);for(int i=0;i<6;i++)DhSurfaceShade.shade(i,SHADE[i]);DhSurfaceShade.shade(0,.6f);assertNull(DhSurfaceShade.finish(2,owner));
        ticket(3,owner);assertNull(DhSurfaceShade.finish(3,owner));
    }
    @Test void distinctCoexistingContainersAtTheSamePositionKeepTheirOwnMetadata(){
        Object owner=new Object(),oldContainer=new Object(),newContainer=new Object(),oldUniform=new Object(),newUniform=new Object();
        var old=ticket(1,owner);var fresh=ticket(1,owner);
        DhSurfaceShade.completed(fresh,CompletableFuture.completedFuture(newContainer));
        DhSurfaceShade.completed(old,CompletableFuture.completedFuture(oldContainer));
        DhSurfaceShade.uniform(oldUniform,oldContainer);DhSurfaceShade.uniform(newUniform,newContainer);
        assertTrue(DhSurfaceShade.matches(owner,oldUniform,SHADE),"current native old container lost valid metadata while replacement was building");
        assertTrue(DhSurfaceShade.matches(owner,newUniform,SHADE));
    }
    @Test void nativePublicationCannotObserveAContainerBeforeItsMetadata(){
        Object owner=new Object(),container=new Object(),uniform=new Object();DhSurfaceShade.uniform(uniform,container);
        var parent=new CompletableFuture<Object>();var published=DhSurfaceShade.beforePublish(ticket(1,owner),parent);
        var observed=published.thenApply(value->DhSurfaceShade.matches(owner,uniform,SHADE));
        assertFalse(published.isDone());parent.complete(container);assertTrue(observed.join());
        assertFalse(published.cancel(true));
    }
    @Test void cancellationStillReachesTheOriginalNativeFuture(){
        Object owner=new Object();var parent=new CompletableFuture<Object>();var published=DhSurfaceShade.beforePublish(ticket(1,owner),parent);
        assertTrue(published.cancel(true));assertTrue(parent.isCancelled());assertTrue(published.isCancelled());
    }

    @Test void allContainersTrustedRequiresEveryContainerToMatchShade() {
        Object owner = new Object(), c1 = new Object(), c2 = new Object(), untrusted = new Object();
        DhSurfaceShade.completed(ticket(1, owner), CompletableFuture.completedFuture(c1));
        DhSurfaceShade.completed(ticket(2, owner), CompletableFuture.completedFuture(c2));
        assertTrue(DhSurfaceShade.allContainersTrusted(owner, java.util.List.of(c1, c2), SHADE));
        assertFalse(DhSurfaceShade.allContainersTrusted(owner, java.util.List.of(c1, untrusted), SHADE));
        assertFalse(DhSurfaceShade.allContainersTrusted(new Object(), java.util.List.of(c1), SHADE));
        DhSurfaceShade.closed(c2);
        assertFalse(DhSurfaceShade.allContainersTrusted(owner, java.util.List.of(c1, c2), SHADE));
    }
}
