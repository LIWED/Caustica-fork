"""Execute the actual RtTerrain coverage cache/mutators without initializing Minecraft.

Production methods and the tracked set class are copied verbatim into a Java
fixture. GPU/streaming collaborators of pruneUndesired are inert; membership,
cache invalidation, bitset construction and FastUtil iterator behavior are real.
"""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "build/lod-coverage-cache-checks"
OUT.mkdir(parents=True, exist_ok=True)
SOURCE = ROOT / "src/main/java/dev/comfyfluffy/caustica/rt/terrain/RtTerrain.java"
production = SOURCE.read_text(encoding="utf-8")


def extract(marker):
    start = production.index(marker)
    opening = production.index("{", start)
    depth, cursor = 1, opening + 1
    while depth:
        depth += (production[cursor] == "{") - (production[cursor] == "}")
        cursor += 1
    return production[start:cursor]


markers = ["public RtLodCoverage.Coverage lodCoverageSnapshot()",
           "private void invalidateLodCoverage()", "private void putCoverageResident(",
           "private SectionGeom removeCoverageResident(", "private void clearCoverageResident()",
           "private final class LodCoverageSet", "private void pruneUndesired(",
           "private static void removeKeysNotIn("]
methods = {marker: extract(marker) for marker in markers}
declarations = []
for name in ("EMPTY_LOD_COVERAGE", "lodCoverageRevision", "cachedLodCoverageRevision",
             "cachedLodCoverage", "published", "empty"):
    match = re.search(r"^    private (?:static final |final )?[^\n;]+\b" + name + r"\b[^\n;]*;", production, re.M)
    assert match, (name, "production field not found")
    declarations.append(match.group().strip())

# Ensure raw mutations cannot bypass the tested wrappers. Iterator and external
# SectionTable mutations are the two deliberately explicit invalidation sites.
for method in ("put", "remove", "clear"):
    assert len(re.findall(r"\bresident\." + method + r"\(", production)) == 1, method
assert re.search(r"private final LongOpenHashSet published = new LodCoverageSet\(\)", production)
assert re.search(r"private final LongOpenHashSet empty = new LodCoverageSet\(\)", production)
assert production.count("table.removePublished(resident, published, g);") == 1
external = production.split("table.removePublished(resident, published, g);", 1)[1]
assert "invalidateLodCoverage();" in external[:160]
prune = methods["private void pruneUndesired("]
assert re.search(r"it\.remove\(\);\s*invalidateLodCoverage\(\);", prune)
assert "invalidateLodCoverage();" in extract("private void clearAsync(")
assert "invalidateLodCoverage();" in extract("private void clear(RtContext ctx, boolean shutdown)")

fixture = '''
package dev.comfyfluffy.caustica.rt.terrain;
import it.unimi.dsi.fastutil.longs.*;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.*;
public final class LodCoverageCacheFixture {
    private boolean ready=true;
    private static final class SectionGeom {}
    private static final class CountedResident extends Long2ObjectOpenHashMap<SectionGeom> {
        long reads;
        @Override public boolean containsKey(long key) { reads++; return super.containsKey(key); }
    }
    private final CountedResident resident=new CountedResident();
    private final LongOpenHashSet desired=new LongOpenHashSet();
    private void removeInFlightNotIn(LongOpenHashSet keep) {}
    private void removeQueuedGroupsNotIn(LongOpenHashSet keep) {}
''' + "\n".join(declarations) + "\n" + "\n".join(methods.values()) + '''
    private static long key(int x,int y,int z) {
        return (x&0x3FFFFFFL)|((z&0x3FFFFFFL)<<26)|((y&0xFFFL)<<52);
    }
    private void publish(long key) { putCoverageResident(key,new SectionGeom()); published.add(key); }
    private static void require(boolean value,String message) {
        if(!value)throw new AssertionError(message);
    }
    private static int count(RtLodCoverage.Coverage coverage) {
        return Arrays.stream(coverage.words()).map(Integer::bitCount).sum();
    }
    private static void assertReadySet(LodCoverageCacheFixture f, String label) {
        var coverage=f.lodCoverageSnapshot();
        if(!f.ready) { require(count(coverage)==0,label+" disabled stale coverage"); return; }
        var expected=new LongOpenHashSet();
        for(var it=f.published.iterator();it.hasNext();) {
            long key=it.nextLong();if(f.resident.containsKey(key))expected.add(key);
        }
        expected.addAll(f.empty);
        require(coverage.valid(),label+" unexpectedly invalid");
        require(count(coverage)==expected.size(),label+" wrong ready set cardinality");
        for(var it=expected.iterator();it.hasNext();) {
            long k=it.nextLong();
            int x=(int)(k<<38>>38)-coverage.minSectionX();
            int z=(int)(k<<12>>38)-coverage.minSectionZ();
            int y=(int)(k>>52)-coverage.minSectionY();
            int index=x+z*coverage.sizeX()+y*coverage.sizeX()*coverage.sizeZ();
            require((coverage.words()[index>>>5]&(1<<(index&31)))!=0,label+" missing ready key");
        }
    }
    public static void main(String[] args) {
        int tests=0;
        long a=key(0,0,0),b=key(1,0,0),c=key(0,0,1);
        var f=new LodCoverageCacheFixture();
        f.publish(a);f.publish(b);
        var first=f.lodCoverageSnapshot();
        long reads=f.resident.reads;
        for(int i=0;i<10000;i++)require(f.lodCoverageSnapshot()==first,"unchanged frame rebuilt cache");
        require(f.resident.reads==reads,"unchanged frames scanned resident keys");
        tests++;

        f.published.remove(b);f.removeCoverageResident(b);f.publish(c);
        var swapped=f.lodCoverageSnapshot();
        require(swapped!=first,"same-count swap retained stale coverage identity");
        require(swapped.sizeX()==1&&swapped.sizeZ()==2,"same-count swap retained stale bounds");
        assertReadySet(f,"same-count swap");tests++;

        f.putCoverageResident(a,new SectionGeom());
        var replaced=f.lodCoverageSnapshot();
        require(replaced!=swapped,"replacement publication did not invalidate");
        require(Arrays.equals(replaced.words(),swapped.words()),"replacement changed unchanged membership");tests++;

        f.empty.add(b);var before=f.lodCoverageSnapshot();
        f.empty.remove(b);var dirtyEmpty=f.lodCoverageSnapshot();
        require(before!=dirtyEmpty&&count(before)==3&&count(dirtyEmpty)==2,"empty dirty transition stale");
        f.publish(b);var converted=f.lodCoverageSnapshot();
        require(converted!=dirtyEmpty&&count(converted)==3,"empty-to-geometry transition stale");
        assertReadySet(f,"empty conversion");tests++;

        f.removeCoverageResident(a); // publication key intentionally remains until SectionTable consumes it
        var evicted=f.lodCoverageSnapshot();
        require(evicted!=converted&&count(evicted)==2,"resident eviction before table publication stale");
        assertReadySet(f,"resident eviction");tests++;

        f.empty.add(key(2,0,0));f.lodCoverageSnapshot();
        f.desired.add(c);
        f.pruneUndesired(new ArrayList<SectionGeom>());
        var pruned=f.lodCoverageSnapshot();
        require(count(pruned)==1,"resident/set iterator prune retained ready bits");
        assertReadySet(f,"iterator prune");tests++;

        var noChange=f.lodCoverageSnapshot();
        f.empty.remove(key(123,0,0));f.empty.clear();f.published.add(c);
        require(noChange==f.lodCoverageSnapshot(),"no-op membership calls dirtied stable cache");tests++;

        f.ready=false;
        require(f.lodCoverageSnapshot()==EMPTY_LOD_COVERAGE,"not-ready exposes stale coverage");
        require(count(f.lodCoverageSnapshot())==0,"not-ready stale nonempty bits");
        f.ready=true;assertReadySet(f,"ready restored");tests++;

        before=f.lodCoverageSnapshot();
        f.invalidateLodCoverage();f.clearCoverageResident();f.empty.clear();f.published.clear();
        var cleared=f.lodCoverageSnapshot();
        require(cleared!=before&&count(cleared)==0,"world clear retained previous generation");
        f.invalidateLodCoverage();
        require(f.lodCoverageSnapshot()!=cleared,"already-empty world clear retained generation identity");
        f.empty.add(b);assertReadySet(f,"new world");tests++;

        f=new LodCoverageCacheFixture();
        f.publish(key(-33554432,0,0));f.publish(key(33554431,0,0));
        var invalid=f.lodCoverageSnapshot();require(!invalid.valid(),"teleport oversized grid accepted");
        require(f.lodCoverageSnapshot()==invalid,"unchanged invalid grid rebuilt every frame");
        f.removeCoverageResident(key(-33554432,0,0));
        require(f.lodCoverageSnapshot().valid(),"valid bounds did not recover after eviction");tests++;

        f=new LodCoverageCacheFixture();
        f.empty.add(a);f.empty.add(b);f.desired.add(a);
        before=f.lodCoverageSnapshot();f.pruneUndesired(new ArrayList<SectionGeom>());
        require(f.lodCoverageSnapshot()!=before&&count(f.lodCoverageSnapshot())==1,
            "empty-only iterator pruning bypassed revision tracking");tests++;

        f=new LodCoverageCacheFixture();f.publish(a);f.publish(b);
        before=f.lodCoverageSnapshot();
        var publishedIterator=f.published.iterator();publishedIterator.nextLong();publishedIterator.remove();
        require(f.lodCoverageSnapshot()!=before&&count(f.lodCoverageSnapshot())==1,
            "published iterator removal bypassed revision tracking");tests++;

        f=new LodCoverageCacheFixture();
        for(int y=-4;y<20;y++)for(int z=0;z<65;z++)for(int x=0;x<65;x++)f.empty.add(key(x,y,z));
        var large=f.lodCoverageSnapshot();
        require(count(large)==101400,"large ready snapshot lost cells");
        reads=f.resident.reads;
        for(int i=0;i<10000;i++)require(f.lodCoverageSnapshot()==large,"large unchanged cache rebuilt");
        require(f.resident.reads==reads,"large unchanged cache performed ready-key lookups");tests++;
        System.out.println("LOD_COVERAGE_CACHE_TESTS="+tests+"; UNCHANGED_LOOKUPS=0; LARGE_READY_KEYS=101400");
    }
}
'''
java_source=OUT/"LodCoverageCacheFixture.java"
java_source.write_text(fixture,encoding="utf-8")
cache=Path(os.environ.get("GRADLE_USER_HOME",str(Path.home()/".gradle")))/"caches/modules-2/files-2.1/it.unimi.dsi/fastutil"
jars=[path for path in cache.rglob("fastutil-*.jar") if not path.name.endswith("-sources.jar")]
assert jars,"Cached FastUtil dependency required"
dependency=OUT/jars[0].name
shutil.copyfile(jars[0],dependency)
java=Path(os.environ.get("JAVA_HOME","D:/program/java25"))/"bin"
subprocess.run([str(java/"javac.exe"),"-cp",str(dependency),"-d",str(OUT),
    str(ROOT/"src/main/java/dev/comfyfluffy/caustica/rt/terrain/RtLodCoverage.java"),str(java_source)],check=True)
result=subprocess.run([str(java/"java.exe"),"-cp",str(OUT)+os.pathsep+str(dependency),
    "dev.comfyfluffy.caustica.rt.terrain.LodCoverageCacheFixture"],check=True,capture_output=True,text=True)
assert SOURCE.read_text(encoding="utf-8")==production,"Production source changed during verification"
case_count=int(re.search(r"LOD_COVERAGE_CACHE_TESTS=(\d+)",result.stdout).group(1))
report={"status":"passed","cache_cases":case_count,"unchanged_calls_per_case":10000,"unchanged_ready_key_lookups":0,
    "large_ready_keys":101400,"production_source_sha256":hashlib.sha256(production.encode()).hexdigest(),
    "extracted_methods":list(methods),"scope":"actual cache/mutator bodies with FastUtil and real bitset builder; Minecraft/GPU not initialized"}
(OUT/"results.json").write_text(json.dumps(report,indent=2),encoding="utf-8")
print(result.stdout.strip())
print(json.dumps(report,indent=2))
