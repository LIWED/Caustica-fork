package dev.comfyfluffy.caustica.rt;

import java.util.*;
import org.junit.jupiter.api.Test;

/** Locks the current-native-leaf publication contract, including partial native/captured coverage. */
final class RtLodCutTest {
    private static final int LIMIT=2_000_000;

    @Test void nativeNearHolePublishesThreeCurrentLeavesWithoutTheirOldParent() {
        var cut=withParent();var leaves=children().subList(0,3);
        for(int frame=0;frame<120;frame++){
            var plan=cut.plan(leaves,tokens(leaves),0,0);
            check(plan.target().size()==3&&plan.nodes().size()==3,"native near hole froze child targets");
            currentOnly(plan,leaves);check(cut.commit(plan),"current-leaf accept");
            check(!cut.publishedTokens().contains(1L),"inactive parent returned");
        }
    }

    @Test void partialNativeMetadataPublishesCurrentLeavesWithoutInactiveParents() {
        var cut=withParent();var current=children().subList(0,2);
        // Source is native identity metadata; only this frame's listed leaves have primary authority.
        var plan=cut.plan(current,tokens(current),0,0);
        check(plan.target().size()==2&&plan.nodes().size()==2,"partial current metadata blocked other leaves");
        currentOnly(plan,current);cut.commit(plan);
        check(cut.publishedTokens().equals(Set.of(10L,11L)),"native-inactive parent supplied missing capture");
    }

    @Test void unreadyLeavesRemainTargetsAndPublishIndependentlyWhenReadyArrives() {
        var cut=withParent();var leaves=children();var ready=new HashSet<Long>();
        var plan=cut.plan(leaves,ready,0,0);
        check(plan.target().size()==4&&plan.nodes().isEmpty(),"unready targets lost or old parent published");
        check(cut.publishedTokens().equals(Set.of(1L)),"planning mutated prior accepted state");
        cut.commit(plan);
        for(int i=0;i<leaves.size();i++){
            ready.add(leaves.get(i).token());plan=cut.plan(leaves,ready,0,0);
            check(plan.target().size()==4&&plan.nodes().size()==i+1,"ready sibling waited for full group");
            currentOnly(plan,leaves);check(cut.commit(plan),"late readiness accept");
        }
    }

    @Test void sameFootprintVersionReplacementNeverPublishesTheOldToken() {
        var cut=withParent();var changed=List.of(new RtLodCut.Node(100,0,0,2,25_000));
        var waiting=cut.plan(changed,Set.of(1L),0,0);
        check(waiting.target().equals(changed)&&waiting.nodes().isEmpty(),"old version remained visible");
        cut.commit(waiting);var ready=cut.plan(changed,Set.of(1L,100L),0,0);
        check(ready.nodes().equals(changed),"new version did not publish");
    }

    @Test void pendingSameFootprintReplacementKeepsTheAcceptedSecondaryGeometry() {
        var cut = new RtLodCut(2, 100);
        var previous = new RtLodCut.Node(1, 0, 0, 0, 40);
        var neighbor = new RtLodCut.Node(2, 64, 0, 0, 40);
        var successor = new RtLodCut.Node(3, 0, 0, 0, 42);
        check(cut.commit(cut.plan(List.of(previous, neighbor), Set.of(1L, 2L), 0, 0, true, false)),
                "initial scene accepted");

        var source = List.of(successor, neighbor);
        var withoutPredecessor = cut.plan(source, Set.of(2L), 0, 0, true, false);
        var waiting = cut.plan(source, Set.of(2L), 0, 0, true, false, Set.of(1L));
        check(tokens(waiting.target()).equals(Set.of(2L, 3L)), "pending generation stopped being requested");
        check(tokens(waiting.nodes()).equals(Set.of(1L, 2L)), "pending generation punched a secondary coverage hole");
        check(!cut.commit(withoutPredecessor) && cut.commit(waiting), "superseded plan changed the publication");

        var replacement = cut.plan(source, Set.of(2L, 3L), 0, 0, true, false, Set.of(1L));
        check(tokens(replacement.nodes()).equals(Set.of(2L, 3L)), "completed successor did not take over");
        check(cut.commit(replacement) && cut.publishedTokens().equals(Set.of(2L, 3L)), "replacement accepted");
    }

    @Test void predecessorRequiresAnExactPositiveSuccessorAndASafeSecondaryFrame() {
        var cut = new RtLodCut(2, 100);
        var old = new RtLodCut.Node(1, 0, 0, 1, 40);
        check(cut.commit(cut.plan(List.of(old), Set.of(1L), 0, 0, true, false)), "initial coarse scene accepted");
        var current = List.of(new RtLodCut.Node(2, 0, 0, 1, 42));
        var previous = Set.of(1L);

        check(cut.plan(current, Set.of(), 0, 0, true, true, previous).nodes().isEmpty(),
                "legacy camera pass received a predecessor");
        check(cut.plan(current, Set.of(), 0, 0, false, false, previous).nodes().isEmpty(),
                "memory pressure kept optional geometry");
        check(cut.plan(List.of(), Set.of(), 0, 0, true, false, previous).nodes().isEmpty(),
                "vanished native region remained a caster");
        var empty = List.of(new RtLodCut.Node(3, 0, 0, 1, 0));
        check(cut.plan(empty, Set.of(), 0, 0, true, false, previous).nodes().isEmpty(),
                "empty current geometry retained old solids");
        var refined = List.of(new RtLodCut.Node(4, 0, 0, 0, 42));
        check(cut.plan(refined, Set.of(), 0, 0, true, false, previous).nodes().isEmpty(),
                "a coarse parent covered an incomplete refinement");
        cut.reset(9);
        check(cut.plan(current, Set.of(), 0, 0, true, false, previous).nodes().isEmpty(),
                "world reset kept predecessor authority");
    }

    @Test void predecessorRespectsTheBudgetAfterAllReadyTargetsAreAdmitted() {
        var cut = new RtLodCut(2, 100);
        var previous = new RtLodCut.Node(1, 0, 0, 0, 70);
        check(cut.commit(cut.plan(List.of(previous), Set.of(1L), 0, 0, true, false)), "initial scene accepted");
        var successor = new RtLodCut.Node(2, 0, 0, 0, 20);
        var ready = new RtLodCut.Node(3, 64, 0, 0, 60);
        var plan = cut.plan(List.of(successor, ready), Set.of(3L), 0, 0, true, false, Set.of(1L));
        check(tokens(plan.target()).equals(Set.of(2L, 3L)), "predecessor altered the desired scene");
        check(plan.nodes().equals(List.of(ready)), "predecessor displaced a ready current mesh");
        budget(plan, 2, 100);
    }

    @Test void nativeCameraCutKeepsDemandForTheSameShadowFootprintAcrossSmallMotion() {
        var cut = new RtLodCut(1, 100_000);
        var previous = new RtLodCut.Node(10, 0, 0, 0, 100_000, true);
        var replacement = new RtLodCut.Node(12, 0, 0, 0, 100_000, false);
        var neighbor = new RtLodCut.Node(11, 64, 0, 0, 100_000, true);
        var initial = cut.plan(List.of(previous, neighbor), Set.of(10L, 11L), 40, 32, true, false);
        check(initial.nodes().equals(List.of(previous)) && cut.commit(initial), "initial shadow footprint");

        var source = List.of(replacement, neighbor);
        var waiting = cut.plan(source, Set.of(10L, 11L), 72, 32, true, false);
        check(waiting.target().equals(List.of(replacement)), "small motion dropped the current replacement demand");
        check(waiting.nodes().equals(List.of(neighbor)) && cut.commit(waiting), "ready fallback or stale leaf published");
        var ready = Set.of(10L, 11L, 12L);
        var arrived = cut.plan(source, ready, 72, 32, true, false);
        check(arrived.nodes().equals(List.of(replacement)) && cut.commit(arrived), "ready replacement lost to temporary fallback");
        currentOnly(arrived, source);
        budget(arrived, 1, 100_000);

        var moved = cut.plan(source, ready, 112, 32, true, false);
        check(moved.nodes().equals(List.of(neighbor)), "motion beyond the retention distance could not acquire a nearer caster");
        var fallbackCamera = cut.plan(source, ready, 72, 32, true, true);
        check(fallbackCamera.nodes().equals(List.of(neighbor)), "camera coverage path inherited shadow priority");
        check(!cut.commit(moved), "superseded plan altered accepted retention");
        check(cut.plan(source, ready, 72, 32, true, false).nodes().equals(List.of(replacement)), "unsubmitted plan altered retention");

        cut.reset(2);
        check(cut.plan(source, ready, 72, 32, true, false).nodes().equals(List.of(neighbor)), "reset retained the old world's footprint");
    }

    @Test void nativeSecondaryBudgetIncludesTheVisibleShoreAndNearbyOffscreenCasters() {
        var cut = new RtLodCut(12, 300_000);
        var first = new RtLodCut.Node(1, 0, 0, 0, 95_000);
        var second = new RtLodCut.Node(2, 64, 0, 0, 95_000);
        var third = new RtLodCut.Node(3, 128, 0, 0, 95_000);
        var shore = new RtLodCut.Node(4, 256, 0, 0, 59_000, true);
        var beyond = new RtLodCut.Node(5, 4096, 0, 0, 95_000, true);
        var source = List.of(first, second, third, shore, beyond);
        var initial = cut.plan(source, tokens(source), 16, 32, true, false);

        check(tokens(initial.nodes()).equals(Set.of(1L, 2L, 4L)),
                "visible shore lost its full geometry under the secondary triangle budget");
        currentOnly(initial, source);
        budget(initial, 12, 300_000);
        check(cut.commit(initial), "initial mixed coverage accepted");

        var moved = cut.plan(source, tokens(source), 24, 32, true, false);
        check(tokens(moved.nodes()).equals(tokens(initial.nodes())),
                "small camera motion changed published reflection and shadow geometry");
        budget(moved, 12, 300_000);
    }

    @Test void readyPublishedFootprintSurvivesBudgetReorderingWithinTheCameraCell() {
        var cut = new RtLodCut(6, 120);
        var established = new RtLodCut.Node(1, 0, 0, 0, 100);
        var distant = new RtLodCut.Node(2, 256, 0, 0, 40);
        var ready = Set.of(1L, 2L);
        var initial = cut.plan(List.of(established, distant), ready, 60, 32, true, false);
        check(initial.nodes().equals(List.of(established)) && cut.commit(initial), "initial coverage accepted");

        var visible = new RtLodCut.Node(2, 256, 0, 0, 40, true);
        var source = List.of(established, visible);
        var nextCell = cut.plan(source, ready, 64, 32, true, false);
        check(nextCell.nodes().equals(List.of(visible)), "crossing a cell did not refresh coverage");
        var sameCell = cut.plan(source, ready, 63, 32, true, false);
        check(sameCell.target().equals(List.of(visible)), "publication changed build demand");
        check(sameCell.nodes().equals(List.of(established)), "ready caster dropped inside the same camera cell");
        budget(sameCell, 6, 120);
        check(!cut.commit(nextCell) && cut.commit(sameCell), "unaccepted cell transition changed coverage");

        var pressure = cut.plan(source, ready, 63, 32, false, false);
        check(pressure.nodes().equals(pressure.target()), "allocation pressure could not release held coverage");
        var crossed = cut.plan(source, ready, 64, 32, true, false);
        check(crossed.nodes().equals(crossed.target()) && cut.commit(crossed), "accepted camera cell refresh");
    }

    @Test void heldCoverageRequiresCurrentReadinessAndYieldsToOverlappingTargets() {
        var cut = new RtLodCut(6, 120);
        var parent = new RtLodCut.Node(1, 0, 0, 1, 100);
        check(cut.commit(cut.plan(List.of(parent), Set.of(1L), 32, 32, true, false)), "initial parent accepted");
        var distant = new RtLodCut.Node(2, 256, 0, 0, 40, true);
        var unavailable = cut.plan(List.of(parent, distant), Set.of(2L), 32, 32, true, false);
        check(unavailable.nodes().equals(List.of(distant)), "lost ready proof retained a caster");

        var child = new RtLodCut.Node(3, 0, 0, 0, 40, true);
        var waiting = cut.plan(List.of(parent, child), Set.of(1L), 32, 32, true, false);
        check(waiting.target().equals(List.of(child)), "fine footprint lost build authority");
        check(waiting.nodes().isEmpty(), "held parent covered an unready fine target");
    }

    @Test void initialTargetReclaimsCoverageFromAnAcceptedFallbackWhenReady() {
        var cut = new RtLodCut(1, 100);
        var wanted = new RtLodCut.Node(1, 0, 0, 0, 100);
        var fallback = new RtLodCut.Node(2, 128, 0, 0, 100);
        var source = List.of(wanted, fallback);
        var waiting = cut.plan(source, Set.of(2L), 32, 32, true, false);
        check(waiting.target().equals(List.of(wanted)) && waiting.nodes().equals(List.of(fallback))
                        && cut.commit(waiting), "fallback occupies the waiting target's budget");

        var arrived = cut.plan(source, Set.of(1L, 2L), 32, 32, true, false);
        check(arrived.target().equals(List.of(wanted)) && arrived.nodes().equals(List.of(wanted)),
                "accepted fallback blocked the original ready footprint");
    }

    @Test void emptyNativeSourceDropsPublishedParentsAndClearsTargets() {
        var cut=withParent();var plan=cut.plan(List.of(),Set.of(1L),0,0);
        check(plan.target().isEmpty()&&plan.nodes().isEmpty(),"empty native source retained stale shell");
        check(cut.commit(plan)&&cut.published().isEmpty(),"empty publication did not commit");
    }

    @Test void budgetOverflowKeepsAnIndependentNearerSubsetAndNoOldCoverage() {
        var cut=new RtLodCut(2,200_000);cut.reset(1);
        var old=List.of(new RtLodCut.Node(1,8192,0,0,100_000));cut.commit(cut.plan(old,tokens(old),0,0));
        var leaves=List.of(new RtLodCut.Node(10,0,0,0,100_000),new RtLodCut.Node(11,64,0,0,100_000),
                new RtLodCut.Node(12,128,0,0,100_000),new RtLodCut.Node(13,256,0,0,Integer.MAX_VALUE));
        var plan=cut.plan(leaves,tokens(leaves),0,0);
        check(tokens(plan.target()).equals(Set.of(10L,11L)),"budget did not select nearest fitting leaves");
        check(plan.nodes().equals(plan.target()),"budget retained old far region");
        budget(plan,2,200_000);currentOnly(plan,leaves);
    }

    @Test void overlappingCandidatesPreferDistanceThenFineWidthThenTokenDeterministically() {
        var cut=new RtLodCut(8,LIMIT);cut.reset(1);
        var source=List.of(new RtLodCut.Node(1,0,0,2,20_000),new RtLodCut.Node(20,0,0,1,100_000),
                new RtLodCut.Node(10,0,0,1,100_000),new RtLodCut.Node(30,128,0,1,100_000));
        var plan=cut.plan(source,tokens(source),0,0);
        check(tokens(plan.target()).equals(Set.of(10L,30L)),"distance/width/token tie policy");
        var reversed=new ArrayList<>(source);Collections.reverse(reversed);
        check(cut.plan(reversed,tokens(source),0,0).target().equals(plan.target()),"input order changed selection");
        disjoint(plan.target());
    }

    @Test void negativeAndLargeCoordinatesUseLongFootprintsWithoutOverlapOrDistanceOverflow() {
        for(int x:new int[]{Integer.MIN_VALUE,-8192,-256,0,Integer.MAX_VALUE-128}){
            var cut=new RtLodCut(8,LIMIT);cut.reset(1);
            var leaves=List.of(new RtLodCut.Node(10,x,0,0,100_000),new RtLodCut.Node(11,x+64,0,0,100_000));
            var plan=cut.plan(leaves,tokens(leaves),x,0);
            check(plan.target().equals(leaves),"coordinate range lost adjacent leaf");disjoint(plan.target());
        }
        var largest=new RtLodCut.Node(1,Integer.MAX_VALUE,Integer.MIN_VALUE,24,1);
        check(largest.width()==1_073_741_824L&&largest.area()==1_152_921_504_606_846_976L,"wide footprint overflow");
        check(largest.distance((double)Integer.MAX_VALUE+64,Integer.MIN_VALUE)==0,"wide AABB distance overflow");
        expectInvalid(()->new RtLodCut.Node(1,0,0,-1,1));
        expectInvalid(()->new RtLodCut.Node(1,0,0,25,1));
        expectInvalid(()->new RtLodCut.Node(1,0,0,0,-1));
    }

    @Test void staleRevisionAndEpochPlansCannotCommitThroughTheCache() {
        var cut=new RtLodCut(8,LIMIT);cut.reset(1);var leaves=children();
        var old=cut.plan(leaves,tokens(leaves),0,0);var same=cut.plan(leaves,tokens(leaves),0,0);
        check(cut.commit(same),"first acceptance failed");check(!cut.commit(old),"stale cached revision accepted");
        for(int frame=0;frame<8;frame++)check(cut.commit(cut.plan(leaves,tokens(leaves),0,0)),"cached current revision rejected");
        var oldEpoch=cut.plan(leaves,tokens(leaves),0,0);cut.reset(2);
        check(!cut.commit(oldEpoch)&&cut.published().isEmpty(),"stale epoch restored old shell");
    }

    @Test void mutatedReadinessSourceAndCameraInvalidateCachedPlanningInputs() {
        var cut=new RtLodCut(1,100_000);cut.reset(1);
        var near=new RtLodCut.Node(10,0,0,0,100_000);var far=new RtLodCut.Node(11,1024,0,0,100_000);
        var source=new ArrayList<>(List.of(near,far));var ready=new HashSet<Long>();
        check(cut.plan(source,ready,0,0).nodes().isEmpty(),"initial readiness");
        ready.add(10L);check(cut.plan(source,ready,0,0).nodes().equals(List.of(near)),"mutated ready set bypassed invalidation");
        source.set(0,new RtLodCut.Node(12,0,0,0,100_000));ready.add(12L);
        check(cut.plan(source,ready,0,0).nodes().get(0).token()==12,"mutated source list bypassed invalidation");
        ready.add(11L);check(cut.plan(source,ready,1024,0).nodes().equals(List.of(far)),"camera change bypassed invalidation");
        // Publication from a different prepared input cannot leak back into later current-source plans.
        cut.commit(cut.plan(List.of(far),Set.of(11L),1024,0));
        check(cut.plan(source,ready,0,0).nodes().get(0).token()==12,"published-state change contaminated current source");
    }

    @Test void planCopiesProtectSourceReadinessAndPublishedStateFromExternalMutation() {
        var cut=new RtLodCut(8,LIMIT);cut.reset(1);
        var source=new ArrayList<>(children());var ready=new HashSet<>(tokens(source));
        var plan=cut.plan(source,ready,0,0);source.clear();ready.clear();
        check(plan.target().size()==4&&plan.nodes().size()==4,"plan borrowed mutable input containers");
        check(cut.published().isEmpty(),"unsubmitted plan mutated publication");
        check(cut.commit(plan)&&cut.published().size()==4,"plan snapshot lost after input mutation");
        check(cut.plan(source,ready,0,0).nodes().isEmpty(),"cache ignored emptied native source");
    }

    @Test void readyCurrentLeavesFillWhileDesiredPayloadsArriveWithoutBlockingThem() {
        var cut=new RtLodCut(2,200_000);cut.reset(1);
        var wantedA=new RtLodCut.Node(10,0,0,0,100_000);
        var wantedB=new RtLodCut.Node(11,64,0,0,100_000);
        var fallbackA=new RtLodCut.Node(20,1024,0,0,100_000);
        var fallbackB=new RtLodCut.Node(21,1088,0,0,100_000);
        var source=List.of(wantedA,wantedB,fallbackA,fallbackB);
        var ready=new HashSet<>(Set.of(20L,21L));
        var waiting=cut.plan(source,ready,0,0);
        check(waiting.target().equals(List.of(wantedA,wantedB)),"payload-less identities disappeared from wanted targets");
        check(waiting.nodes().equals(List.of(fallbackA,fallbackB)),"ready active fallback vanished while wanted payloads were missing");
        check(cut.commit(waiting),"fallback commit");
        ready.add(10L);var first=cut.plan(source,ready,0,0);
        check(first.target().equals(waiting.target()),"fallback contaminated wanted priorities");
        check(first.nodes().equals(List.of(wantedA,fallbackA)),"first ready target did not displace fallback");
        check(cut.commit(first),"partial target commit");
        ready.add(11L);var complete=cut.plan(source,ready,0,0);
        check(complete.nodes().equals(List.of(wantedA,wantedB)),"ready targets were blocked by prior fallback");
        currentOnly(complete,source);budget(waiting,2,200_000);budget(first,2,200_000);
        var gone=cut.plan(List.of(wantedA,wantedB),Set.of(20L,21L),0,0);
        check(gone.nodes().isEmpty(),"fallback revived leaves absent from current native source");
        currentOnly(waiting,source);currentOnly(first,source);
    }

    @Test void visibleMetadataWithoutPayloadRemainsWantedAndVisibilityChangesInvalidateCache() {
        var cut=new RtLodCut(1,100_000);cut.reset(1);
        var near=new RtLodCut.Node(10,0,0,0,100_000);
        var visible=new RtLodCut.Node(20,1024,0,0,100_000,true);
        check(!near.cameraVisible(),"legacy node unexpectedly claims native visibility");
        var source=new ArrayList<>(List.of(near,visible));
        var ready=new HashSet<>(Set.of(10L));
        var waiting=cut.plan(source,ready,0,0);
        check(waiting.target().equals(List.of(visible)),"visible metadata without payload was not requested first");
        check(waiting.nodes().equals(List.of(near)),"visible capture request destroyed ready current fallback");
        ready.add(20L);var arrived=cut.plan(source,ready,0,0);
        check(arrived.nodes().equals(List.of(visible)),"visible target arrival did not displace fallback");
        source.set(0,new RtLodCut.Node(10,0,0,0,100_000,true));
        source.set(1,new RtLodCut.Node(20,1024,0,0,100_000,false));
        check(cut.plan(source,ready,0,0).target().equals(List.of(source.get(0))),"visibility-only change reused stale cached priority");
        var roomy=new RtLodCut(2,200_000);roomy.reset(1);
        var both=roomy.plan(List.of(near,visible),Set.of(10L,20L),0,0);
        check(both.nodes().equals(List.of(visible,near)),"visible hint hard-culled screen-external current geometry");
    }

    @Test void memoryPressureCanDisableFallbackAndRejectSupersededSameRevisionPlans() {
        var cut=new RtLodCut(1,100_000);cut.reset(1);
        var wanted=new RtLodCut.Node(10,0,0,0,100_000,true);
        var fallback=new RtLodCut.Node(20,1024,0,0,100_000);
        var source=List.of(wanted,fallback);var ready=Set.of(20L);
        check(cut.commit(cut.plan(source,ready,0,0,true)),"initial fallback publication");
        var filled=cut.plan(source,ready,0,0,true);
        var trimmed=cut.plan(source,ready,0,0,false);
        check(filled.epoch()==trimmed.epoch()&&filled.revision()==trimmed.revision(),"planning advanced publication revision");
        check(filled.nodes().equals(List.of(fallback))&&trimmed.nodes().isEmpty(),"pressure flag did not invalidate fallback cache");
        check(trimmed.target().equals(List.of(wanted)),"pressure removed unready wanted capture demand");
        check(!cut.commit(filled),"superseded same-revision fallback plan committed after pressure trim");
        check(cut.publishedTokens().equals(Set.of(20L)),"planning trim prematurely removed accepted fallback protection");
        check(cut.commit(trimmed)&&cut.published().isEmpty(),"trimmed plan did not release old fallback publication");
        var resumed=cut.plan(source,ready,0,0,true);
        check(resumed.nodes().equals(List.of(fallback)),"cleared pressure failed to restore active fallback");
        var stillTrimmed=cut.plan(source,ready,0,0,false);
        check(!cut.commit(resumed)&&cut.commit(stillTrimmed),"pressure toggle accepted superseded cached plan");
    }

    @Test void readyActiveParentCannotCoverAnUnreadyWantedFineLeaf() {
        var cut=withParent();
        var parent=new RtLodCut.Node(1,0,0,2,20_000);
        var child=new RtLodCut.Node(10,0,0,1,100_000,true);
        var source=List.of(parent,child);
        var waiting=cut.plan(source,Set.of(1L),0,0);
        check(waiting.target().equals(List.of(child)),"coarse active parent displaced desired fine metadata");
        check(waiting.nodes().isEmpty(),"ready coarse fallback covered an unready wanted fine footprint");
        check(cut.commit(waiting)&&cut.published().isEmpty(),"active coarse publication survived fine native authority");
        var far=new RtLodCut.Node(20,1024,0,0,100_000);
        var tight=new RtLodCut(1,100_000);tight.reset(1);
        var disjoint=tight.plan(List.of(parent,child,far),Set.of(1L,20L),0,0);
        check(disjoint.target().equals(List.of(child))&&disjoint.nodes().equals(List.of(far)),
                "wanted-footprint guard also removed unrelated current ready fallback");
    }

    private static RtLodCut withParent(){
        var cut=new RtLodCut(2048,LIMIT);cut.reset(1);
        var parent=List.of(new RtLodCut.Node(1,0,0,2,20_000));
        check(cut.commit(cut.plan(parent,tokens(parent),0,0)),"bootstrap parent");return cut;
    }
    private static List<RtLodCut.Node> children(){return List.of(
            new RtLodCut.Node(10,0,0,1,100_000),new RtLodCut.Node(11,128,0,1,100_000),
            new RtLodCut.Node(12,0,128,1,100_000),new RtLodCut.Node(13,128,128,1,100_000));}
    private static Set<Long> tokens(List<RtLodCut.Node> nodes){var out=new HashSet<Long>();for(var n:nodes)out.add(n.token());return out;}
    @Test void smallMotionKeepsTheAcceptedShadowSearchAnchorDuringLeafReplacement() {
        var cut = new RtLodCut(1, 50);
        var previous = new RtLodCut.Node(1, 0, 0, 2, 50);
        var left = new RtLodCut.Node(10, 64, 0, 0, 50);
        var right = new RtLodCut.Node(11, 128, 0, 0, 50);
        var source = List.of(left, right);
        var ready = Set.of(10L, 11L);
        check(cut.commit(cut.plan(List.of(previous), Set.of(1L), 126, 32, true, false)), "initial shadow anchor");

        var tentative = cut.plan(source, ready, 155, 32, true, false);
        check(tentative.nodes().equals(List.of(right)), "new camera outside the small-motion region");
        var nearby = cut.plan(source, ready, 132, 32, true, false);
        check(nearby.nodes().equals(List.of(left)), "unaccepted plan or small motion moved the shadow selection anchor");
        check(!cut.commit(tentative), "superseded plan changed the anchor");
        check(cut.commit(nearby), "nearby shadow plan accepted");

        var missingLeft = cut.plan(List.of(right), Set.of(11L), 132, 32, true, false);
        check(missingLeft.nodes().equals(List.of(right)), "anchor kept a leaf outside the current catalogue");
        check(cut.commit(missingLeft), "temporary native catalogue accepted");
        var restored = cut.plan(source, ready, 132, 32, true, false);
        check(restored.nodes().equals(List.of(left)), "temporary native catalogue changed the anchored preference");

        check(cut.commit(cut.plan(source, ready, 180, 32, true, false)), "large movement refreshes shadow anchor");
        check(cut.published().equals(List.of(right)), "large movement must refresh the caster cut");
    }

    private static void currentOnly(RtLodCut.Plan plan,List<RtLodCut.Node> source){
        check(source.containsAll(plan.target())&&source.containsAll(plan.nodes()),"publication contains native-inactive leaf");
        budget(plan,2048,LIMIT);disjoint(plan.target());disjoint(plan.nodes());
    }
    private static void budget(RtLodCut.Plan plan,int nodes,int triangles){
        check(plan.target().size()<=nodes&&plan.nodes().size()<=nodes,"node budget");
        check(plan.target().stream().mapToLong(RtLodCut.Node::triangles).sum()<=triangles,"triangle budget");
        check(plan.nodes().stream().mapToLong(RtLodCut.Node::triangles).sum()<=triangles,"publication triangle budget");
    }
    private static void disjoint(List<RtLodCut.Node> nodes){for(int i=0;i<nodes.size();i++)for(int j=0;j<i;j++)check(!nodes.get(i).overlaps(nodes.get(j)),"overlapping publication");}
    private static void expectInvalid(Runnable action){try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("invalid node accepted");}
    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    public static void main(String[] args){
        var t=new RtLodCutTest();
        t.readyPublishedFootprintSurvivesBudgetReorderingWithinTheCameraCell();
        t.heldCoverageRequiresCurrentReadinessAndYieldsToOverlappingTargets();
        t.initialTargetReclaimsCoverageFromAnAcceptedFallbackWhenReady();
        t.nativeNearHolePublishesThreeCurrentLeavesWithoutTheirOldParent();
        t.partialNativeMetadataPublishesCurrentLeavesWithoutInactiveParents();
        t.unreadyLeavesRemainTargetsAndPublishIndependentlyWhenReadyArrives();
        t.sameFootprintVersionReplacementNeverPublishesTheOldToken();
        t.emptyNativeSourceDropsPublishedParentsAndClearsTargets();
        t.budgetOverflowKeepsAnIndependentNearerSubsetAndNoOldCoverage();
        t.overlappingCandidatesPreferDistanceThenFineWidthThenTokenDeterministically();
        t.negativeAndLargeCoordinatesUseLongFootprintsWithoutOverlapOrDistanceOverflow();
        t.staleRevisionAndEpochPlansCannotCommitThroughTheCache();
        t.mutatedReadinessSourceAndCameraInvalidateCachedPlanningInputs();
        t.planCopiesProtectSourceReadinessAndPublishedStateFromExternalMutation();
        t.readyCurrentLeavesFillWhileDesiredPayloadsArriveWithoutBlockingThem();
        t.visibleMetadataWithoutPayloadRemainsWantedAndVisibilityChangesInvalidateCache();
        t.memoryPressureCanDisableFallbackAndRejectSupersededSameRevisionPlans();
        t.readyActiveParentCannotCoverAnUnreadyWantedFineLeaf();
        System.out.println("RtLodCut current-native-leaf contract: 18 scenarios PASS");
    }
}
