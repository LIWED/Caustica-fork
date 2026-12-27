#!/usr/bin/env python3
"""Read one Nsight Graphics GPU Trace through the local MCP server."""

import argparse
import json
import sys
import urllib.request


def post_rpc(url, payload, session_id=None):
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream",
        "MCP-Protocol-Version": "2025-11-25",
    }
    if session_id:
        headers["Mcp-Session-Id"] = session_id
    request = urllib.request.Request(url, data=json.dumps(payload).encode("utf-8"), headers=headers)
    with urllib.request.urlopen(request, timeout=120) as response:
        body = response.read().decode("utf-8")
        session_id = response.headers.get("Mcp-Session-Id", session_id)
    if not body.strip():
        return None, session_id
    messages = []
    for block in body.split("\n\n"):
        for line in block.splitlines():
            if line.startswith("data:"):
                value = line[5:].strip()
                if value:
                    messages.append(json.loads(value))
    if not messages:
        raise RuntimeError("MCP returned no JSON messages")
    return messages[-1], session_id


def connect(url):
    message, session_id = post_rpc(url, {
        "jsonrpc": "2.0",
        "id": 1,
        "method": "initialize",
        "params": {
            "protocolVersion": "2025-11-25",
            "capabilities": {},
            "clientInfo": {"name": "caustica-perf-loop", "version": "1.0"},
        },
    })
    if "error" in message:
        raise RuntimeError(message["error"])
    post_rpc(url, {"jsonrpc": "2.0", "method": "notifications/initialized"}, session_id)
    return session_id


def call_tool(url, session_id, name, arguments, request_id):
    message, _ = post_rpc(url, {
        "jsonrpc": "2.0",
        "id": request_id,
        "method": "tools/call",
        "params": {"name": name, "arguments": arguments},
    }, session_id)
    if "error" in message:
        raise RuntimeError(message["error"])
    result = message["result"]
    if result.get("isError"):
        raise RuntimeError(result)
    for item in result.get("content", []):
        if item.get("type") == "text":
            return json.loads(item["text"])
    raise RuntimeError("MCP tool returned no text content")


def query(url, session_id, artifact_id, entity, request_id, **kwargs):
    return call_tool(url, session_id, "ngfx_query", {
        "artifactId": artifact_id,
        "from": entity,
        **kwargs,
    }, request_id)


def rows_as_dicts(response):
    columns = response["columns"]
    return [dict(zip(columns, row)) for row in response["rows"]]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("trace")
    parser.add_argument("--url", default="http://127.0.0.1:7661/mcp")
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--assert-frame-ms", type=float)
    parser.add_argument("--assert-probe-percent", type=float)
    parser.add_argument("--assert-no-trace-ser", action="store_true")
    args = parser.parse_args()

    session_id = connect(args.url)
    artifact = call_tool(args.url, session_id, "ngfx_open_artifact", {"path": args.trace}, 2)
    artifact_id = artifact["artifact"]["artifactId"]

    frames = rows_as_dicts(query(args.url, session_id, artifact_id, "frames", 3, limit=5))
    actions = rows_as_dicts(query(
        args.url, session_id, artifact_id, "actions", 4,
        select=["queue", "action.kind", "duration_us"],
        orderBy=[{"field": "duration_us", "direction": "desc"}],
        limit=12,
    ))
    metric_names = [
        "frame.gpu_time_ms",
        "range.gpu_time_ms",
        "tpc__warp_launch_cycles_stalled_shader_cs_reason_register_allocation.avg.pct_of_peak_sustained_elapsed",
        "smsp__inst_executed.avg.pct_of_peak_sustained_elapsed",
        "rtcore__cycles_executed.avg.pct_of_peak_sustained_elapsed",
        "LTS.TriageSCG.lts__throughput.avg.pct_of_peak_sustained_elapsed",
        "FBSP.TriageSCG.dramc__throughput.avg.pct_of_peak_sustained_elapsed",
        "GPUTrace.PCSampler.tpc__warps_inactive_sm_active.avg.pct_of_peak_sustained_elapsed",
        "GPUTrace.PCSampler.tpc__warps_active_shader_raygen.avg.pct_of_peak_sustained_elapsed",
    ]
    metrics = rows_as_dicts(query(
        args.url, session_id, artifact_id, "metrics", 5,
        select=["name", "value", "unit", "range"],
        where={"in": ["name", metric_names]},
        limit=20,
    ))
    shaders = rows_as_dicts(query(
        args.url, session_id, artifact_id, "shader_profiler", 6,
        select=["shader", "shaderStage", "samples", "samplePercent", "dominantStalls", "sourcePath"],
        orderBy=[{"field": "samplePercent", "direction": "desc"}],
        limit=12,
    ))
    hotspots = rows_as_dicts(query(
        args.url, session_id, artifact_id, "shader_profiler_hotspots", 7,
        select=["shader", "shaderStage", "sourceType", "sourcePath", "sourceLine", "samplePercent", "dominantStalls"],
        orderBy=[{"field": "samplePercent", "direction": "desc"}],
        limit=12,
    ))

    frame_ms = frames[0]["presentation_time_ms"]
    trace_ms = [row["duration_us"] / 1000.0 for row in actions if row["action.kind"] == "trace_rays"]
    metric_map = {row["name"]: row["value"] for row in metrics}
    probe_percent = sum(
        row["samplePercent"] for row in hotspots
        if row.get("sourceType") == "source" and "lighting_probe" in (row.get("sourcePath") or "")
    )
    trace_ser_percent = sum(
        row["samplePercent"] for row in hotspots
        if row.get("sourceType") == "source" and "trace_ser" in (row.get("sourcePath") or "")
    )

    summary = {
        "trace": args.trace,
        "frame_ms": frame_ms,
        "trace_rays_ms": trace_ms,
        "dlss_rr_ms": next((row["value"] for row in metrics if row["name"] == "range.gpu_time_ms"), None),
        "register_allocation_stall_percent": metric_map.get(metric_names[2]),
        "sm_throughput_percent": metric_map.get(metric_names[3]),
        "rtcore_percent": metric_map.get(metric_names[4]),
        "l2_percent": metric_map.get(metric_names[5]),
        "dram_percent": metric_map.get(metric_names[6]),
        "inactive_warps_percent": metric_map.get(metric_names[7]),
        "raygen_active_warps_percent": metric_map.get(metric_names[8]),
        "lighting_probe_percent": probe_percent,
        "trace_ser_percent": trace_ser_percent,
        "top_shaders": shaders,
        "top_hotspots": hotspots,
    }

    failures = []
    if args.assert_frame_ms is not None and frame_ms > args.assert_frame_ms:
        failures.append(f"frame {frame_ms:.3f} ms > {args.assert_frame_ms:.3f} ms")
    if args.assert_probe_percent is not None and probe_percent > args.assert_probe_percent:
        failures.append(f"lighting probe {probe_percent:.3f}% > {args.assert_probe_percent:.3f}%")
    if args.assert_no_trace_ser and trace_ser_percent > 0.0:
        failures.append(f"trace_ser still present: {trace_ser_percent:.3f}%")

    if args.json:
        print(json.dumps(summary, indent=2, ensure_ascii=False))
    else:
        print(f"trace: {args.trace}")
        print(f"frame: {frame_ms:.3f} ms")
        print(f"trace_rays: {', '.join(f'{value:.3f} ms' for value in trace_ms)}")
        print(f"DLSS-RR: {summary['dlss_rr_ms']} ms")
        print(f"register allocation stall: {summary['register_allocation_stall_percent']:.2f}%")
        print(f"lighting probe: {probe_percent:.3f}%")
        print(f"trace_ser: {trace_ser_percent:.3f}%")
        print("top shaders:")
        for row in shaders[:8]:
            print(f"  {row['samplePercent']:.3f}% {row.get('sourcePath') or row['shader']}")
        print("top hotspots:")
        for row in hotspots[:8]:
            print(f"  {row['samplePercent']:.3f}% {row.get('sourcePath') or row['shader']}:{row.get('sourceLine')}")

    if failures:
        for failure in failures:
            print(f"FAIL: {failure}", file=sys.stderr)
        return 1
    print("PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
