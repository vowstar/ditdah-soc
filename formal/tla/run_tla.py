#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Exhaustive TLC runner, negative-control verifier, and RTL replay trace extractor."""

from __future__ import annotations

import argparse
import glob
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from time import monotonic

REPO_ROOT = Path(__file__).resolve().parents[2]
TLA_DIR = Path(__file__).resolve().parent
SPEC_PATH = TLA_DIR / "SocInterconnect.tla"
CFG_PATH = TLA_DIR / "SocInterconnect.cfg"


def java_major_version(java_bin: Path) -> int:
    try:
        proc = subprocess.run([str(java_bin), "-version"], capture_output=True, text=True, timeout=5)
        out = proc.stderr + "\n" + proc.stdout
        m = re.search(r'version\s+"(\d+)(?:\.(\d+))?', out)
        if not m:
            return 0
        major = int(m.group(1))
        if major == 1 and m.group(2):
            return int(m.group(2))
        return major
    except (OSError, subprocess.SubprocessError):
        return 0


def find_java_bin(explicit: str | None = None) -> Path:
    candidates: list[Path] = []
    for env_key in ("JAVA_BIN", "DITDAH_JAVA"):
        val = os.environ.get(env_key)
        if val:
            candidates.append(Path(val))
    if explicit:
        candidates.insert(0, Path(explicit))
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        candidates.append(Path(java_home) / "bin/java")
    which_java = shutil.which("java")
    if which_java:
        candidates.append(Path(which_java))
    for pattern in ("/usr/lib/jvm/*/bin/java", "/nix/store/*openjdk*/bin/java", "/nix/store/*jdk*/bin/java"):
        candidates.extend(Path(p) for p in sorted(glob.glob(pattern), reverse=True))

    seen: set[Path] = set()
    best: tuple[int, Path] | None = None
    for cand in candidates:
        try:
            resolved = cand.resolve()
        except OSError:
            continue
        if resolved in seen or not resolved.is_file() or not os.access(resolved, os.X_OK):
            continue
        seen.add(resolved)
        ver = java_major_version(resolved)
        if ver >= 11:
            if explicit and cand == Path(explicit):
                return resolved
            if best is None or ver > best[0]:
                best = (ver, resolved)
    if best is not None:
        return best[1]
    raise FileNotFoundError("No Java >= 11 runtime found; set JAVA_BIN or JAVA_HOME.")


def find_tlc_jar(explicit: str | None = None) -> Path:
    candidates: list[Path] = []
    if explicit:
        candidates.append(Path(explicit))
    for env_key in ("TLC_JAR", "TLA2TOOLS_JAR"):
        val = os.environ.get(env_key)
        if val:
            candidates.append(Path(val))
    candidates.extend([
        REPO_ROOT / "build/tools/tla2tools.jar",
        Path("/usr/share/java/tla2tools.jar"),
        Path("/usr/local/share/java/tla2tools.jar"),
        Path(tempfile.gettempdir()) / "tla2tools/tla2tools.jar",
    ])
    for cand in candidates:
        if cand.is_file():
            return cand.resolve()
    raise FileNotFoundError("tla2tools.jar not found; set TLC_JAR=/path/to/tla2tools.jar.")


def parse_tlc_stats(output: str) -> dict:
    m_states = re.search(r"(\d+)\s+states generated,\s+(\d+)\s+distinct states found", output)
    m_depth = re.search(r"depth of the complete state graph search is\s+(\d+)", output)
    return {
        "statesGenerated": int(m_states.group(1)) if m_states else 0,
        "distinctStates": int(m_states.group(2)) if m_states else 0,
        "depth": int(m_depth.group(1)) if m_depth else 0,
    }


def run_tlc(
    *,
    java_bin: Path,
    tlc_jar: Path,
    cfg_path: Path,
    metadir: Path,
    extra_args: list[str] | None = None,
    workers: str = "auto",
    heap: str = "2G",
) -> tuple[int, str, float]:
    if metadir.exists():
        shutil.rmtree(metadir)
    metadir.mkdir(parents=True, exist_ok=True)
    cmd = [
        str(java_bin),
        "-XX:+UseParallelGC",
        f"-Xmx{heap}",
        "-cp",
        str(tlc_jar),
        "tlc2.TLC",
        "-workers",
        workers,
        "-cleanup",
        "-noGenerateSpecTE",
        "-metadir",
        str(metadir),
        *(extra_args or []),
        "-config",
        str(cfg_path),
        str(SPEC_PATH),
    ]
    t0 = monotonic()
    proc = subprocess.run(cmd, cwd=REPO_ROOT, capture_output=True, text=True)
    elapsed = round(monotonic() - t0, 2)
    return proc.returncode, proc.stdout + "\n" + proc.stderr, elapsed


def parse_trace_states(trace_text: str) -> list[tuple[str, dict[str, str]]]:
    blocks = re.split(r"(?=^\\\* <)", trace_text, flags=re.MULTILINE)
    states: list[tuple[str, dict[str, str]]] = []
    for blk in blocks:
        m_act = re.match(r"^\\\* <([A-Za-z0-9_]+)\b", blk)
        if not m_act:
            continue
        action = m_act.group(1)
        vals: dict[str, str] = {}
        for m_kv in re.finditer(r"^/\\\s+([A-Za-z0-9_]+)\s*=\s*(.+)$", blk, flags=re.MULTILINE):
            vals[m_kv.group(1)] = m_kv.group(2).strip().strip('"')
        if vals:
            states.append((action, vals))
    return states


def extract_replay_trace(trace_path: Path) -> dict:
    states = parse_trace_states(trace_path.read_text(encoding="utf-8"))
    if not states:
        raise RuntimeError(f"Empty TLC trace: {trace_path}")

    events: list[dict] = []
    m1_w_before_aw = False
    m1_seen_aw = False
    m1_seen_w = False

    for idx in range(1, len(states)):
        action, cur = states[idx]
        prev = states[idx - 1][1]

        if action == "M1IssueWrite":
            m1_w_before_aw = False
            m1_seen_aw = False
            m1_seen_w = False
        elif action == "XbarAcceptAW":
            m1_seen_aw = True
            if m1_seen_w:
                m1_w_before_aw = True
        elif action == "XbarAcceptW":
            m1_seen_w = True
            if not m1_seen_aw:
                m1_w_before_aw = True

        # Record transactions at their exact TLC linearization (commit/sample/error) point
        if action == "RouterExecW_M0":
            events.append({
                "master": "M0",
                "op": "WR",
                "addr": prev["m0Addr"],
                "id": int(prev["m0Id"]),
                "wLo": int(prev["m0WLo"]),
                "wHi": int(prev["m0WHi"]),
                "expResp": "DECERR" if prev["rtWTarget"] == "ERR" else "OKAY",
            })
        elif action == "RouterExecW_M1":
            events.append({
                "master": "M1",
                "op": "WR",
                "addr": prev["brWAddr"],
                "id": 0,
                "wData": int(prev["brWData"]),
                "wBeforeAw": m1_w_before_aw,
                "expResp": "OKAY",
            })
        elif action == "XbarLocalWriteCommit":
            events.append({
                "master": "M1",
                "op": "WR",
                "addr": prev["xbWAddr"],
                "id": 0,
                "wData": int(prev["xbWData"]),
                "wBeforeAw": m1_w_before_aw,
                "expResp": "OKAY",
            })
        elif action == "XbarReturnB" and prev["xbWState"] == "ERR_B":
            events.append({
                "master": "M1",
                "op": "WR",
                "addr": prev["m1Addr"],
                "id": 0,
                "wData": int(prev["m1WData"]),
                "wBeforeAw": m1_w_before_aw,
                "expResp": "DECERR",
            })
        elif action == "RouterFwdSlaveAR" and prev["rtROwner"] == "M0":
            events.append({
                "master": "M0",
                "op": "RD",
                "addr": prev["rtRAddr"],
                "id": int(prev["rtRId"]),
                "expResp": "OKAY",
                "expLo": int(cur["m0ExpLo"]),
                "expHi": int(cur["m0ExpHi"]),
            })
        elif action == "RouterAcceptAR_M0" and cur["rtRTarget"] == "ERR":
            events.append({
                "master": "M0",
                "op": "RD",
                "addr": prev["m0Addr"],
                "id": int(prev["m0Id"]),
                "expResp": "DECERR",
                "expLo": 0,
                "expHi": 0,
            })
        elif action == "RouterFwdSlaveAR" and prev["rtROwner"] == "M1":
            events.append({
                "master": "M1",
                "op": "RD",
                "addr": prev["brRAddr"],
                "id": 0,
                "expResp": "OKAY",
                "expData": int(cur["m1ExpData"]),
            })
        elif action == "XbarLocalReadExec":
            events.append({
                "master": "M1",
                "op": "RD",
                "addr": prev["xbRAddr"],
                "id": 0,
                "expResp": "OKAY",
                "expData": int(cur["m1ExpData"]),
            })
        elif action == "XbarAcceptAR" and cur["xbRTarget"] == "ERR":
            events.append({
                "master": "M1",
                "op": "RD",
                "addr": prev["m1Addr"],
                "id": 0,
                "expResp": "DECERR",
                "expData": 0,
            })

    final_state = states[-1][1]
    return {
        "name": trace_path.name,
        "states": len(states),
        "events": events,
        "finalMem": {
            "sharedLo": int(final_state["memSharedLo"]),
            "sharedHi": int(final_state["memSharedHi"]),
            "distLo": int(final_state["memDistLo"]),
            "distHi": int(final_state["memDistHi"]),
            "local": int(final_state["memLocal"]),
        },
    }


def generate_replay_traces(
    java_bin: Path,
    tlc_jar: Path,
    work_dir: Path,
    num_traces: int = 16,
    depth: int = 120,
    seed: int = 2026,
) -> Path:
    sim_dir = work_dir / "sim_traces"
    if sim_dir.exists():
        shutil.rmtree(sim_dir)
    sim_dir.mkdir(parents=True, exist_ok=True)
    sim_cfg = work_dir / "sim.cfg"
    sim_cfg.write_text(
        "SPECIFICATION Spec\nCONSTANTS BUG_MODE = \"NONE\"\n"
        "INVARIANTS TypeOK NoOrphanResponse ResponseRoutingExact DataIntegrity\n",
        encoding="utf-8",
    )
    prefix = sim_dir / "trace"
    rc, out, elapsed = run_tlc(
        java_bin=java_bin,
        tlc_jar=tlc_jar,
        cfg_path=sim_cfg,
        metadir=work_dir / "meta_sim",
        extra_args=["-seed", str(seed), "-depth", str(depth), "-simulate", f"num={num_traces},file={prefix}"],
        workers="1",
        heap="1G",
    )
    if rc != 0:
        raise RuntimeError(f"TLC simulation trace generation failed (rc={rc}):\n{out[-2000:]}")

    trace_files = sorted(sim_dir.glob("trace_*"))
    if len(trace_files) < num_traces:
        raise RuntimeError(f"Expected {num_traces} TLC traces, found {len(trace_files)}")

    parsed = [extract_replay_trace(p) for p in trace_files]
    total_events = sum(len(t["events"]) for t in parsed)
    out_json = work_dir / "tlc_replay_traces.json"
    out_json.write_text(
        json.dumps(
            {
                "spec": "SocInterconnect",
                "seed": seed,
                "depth": depth,
                "traceCount": len(parsed),
                "totalEvents": total_events,
                "seconds": elapsed,
                "traces": parsed,
            },
            indent=2,
        ) + "\n",
        encoding="utf-8",
    )
    return out_json


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work-dir", type=Path, default=REPO_ROOT / "build/tla")
    parser.add_argument("--java-bin", type=str, default=None)
    parser.add_argument("--tlc-jar", type=str, default=None)
    parser.add_argument("--traces-only", action="store_true")
    parser.add_argument("--num-traces", type=int, default=16)
    parser.add_argument("--trace-depth", type=int, default=120)
    args = parser.parse_args()

    work_dir = args.work_dir.resolve()
    work_dir.mkdir(parents=True, exist_ok=True)
    java_bin = find_java_bin(args.java_bin)
    tlc_jar = find_tlc_jar(args.tlc_jar)

    if args.traces_only:
        out_json = generate_replay_traces(java_bin, tlc_jar, work_dir, args.num_traces, args.trace_depth)
        meta = json.loads(out_json.read_text(encoding="utf-8"))
        print(
            f"[tla] Exported {meta['traceCount']} TLC traces ({meta['totalEvents']} events) "
            f"in {meta['seconds']}s -> {out_json}"
        )
        return 0

    print(f"[tla] Running exhaustive TLC on {SPEC_PATH.name} (safety + deadlock + liveness)...")
    rc, out, clean_s = run_tlc(
        java_bin=java_bin,
        tlc_jar=tlc_jar,
        cfg_path=CFG_PATH,
        metadir=work_dir / "meta_clean",
    )
    clean_stats = parse_tlc_stats(out)
    if rc != 0 or "No error has been found." not in out or clean_stats["distinctStates"] <= 1:
        raise AssertionError(
            f"Clean TLC model failed or explored trivial state space "
            f"(rc={rc}, distinct={clean_stats['distinctStates']}):\n{out[-2500:]}"
        )
    print(
        f"[tla] PASS clean model: {clean_stats['statesGenerated']:,} generated, "
        f"{clean_stats['distinctStates']:,} distinct, depth={clean_stats['depth']}, {clean_s}s"
    )

    neg_specs = [
        (
            "misroute_resp",
            "MISROUTE_RESP",
            False,
            (
                "Invariant NoOrphanResponse is violated",
                "Invariant ResponseRoutingExact is violated",
            ),
        ),
        (
            "w_before_aw_deadlock",
            "W_BEFORE_AW_DEADLOCK",
            True,
            (
                "Temporal property AllRequestsComplete was violated",
                "Temporal properties were violated",
                "Deadlock reached",
            ),
        ),
    ]
    neg_results: list[dict] = []
    for name, bug_mode, check_liveness, expected_markers in neg_specs:
        cfg_lines = [
            "SPECIFICATION Spec",
            f'CONSTANTS BUG_MODE = "{bug_mode}"',
            "INVARIANTS TypeOK NoOrphanResponse ResponseRoutingExact DataIntegrity",
        ]
        if check_liveness:
            cfg_lines.append("PROPERTIES AllRequestsComplete")
        neg_cfg = work_dir / f"neg_{name}.cfg"
        neg_cfg.write_text("\n".join(cfg_lines) + "\n", encoding="utf-8")
        nrc, nout, ns = run_tlc(
            java_bin=java_bin,
            tlc_jar=tlc_jar,
            cfg_path=neg_cfg,
            metadir=work_dir / f"meta_neg_{name}",
        )
        matched = [m for m in expected_markers if m in nout]
        if nrc == 0 or not matched:
            raise AssertionError(
                f"Negative control {name} was NOT caught as expected (rc={nrc}, markers={expected_markers}):\n"
                f"{nout[-2000:]}"
            )
        nstats = parse_tlc_stats(nout)
        neg_results.append({
            "name": name,
            "bugMode": bug_mode,
            "status": "CAUGHT",
            "matchedViolation": matched[0],
            "seconds": ns,
            **nstats,
        })
        print(
            f"[tla] CAUGHT negative control '{name}' ({matched[0]}): "
            f"{nstats['statesGenerated']:,} generated, {nstats['distinctStates']:,} distinct, {ns}s"
        )

    traces_json = generate_replay_traces(java_bin, tlc_jar, work_dir, args.num_traces, args.trace_depth)
    tmeta = json.loads(traces_json.read_text(encoding="utf-8"))
    print(
        f"[tla] Exported {tmeta['traceCount']} TLC traces ({tmeta['totalEvents']} linearized events) "
        f"in {tmeta['seconds']}s -> {traces_json}"
    )

    try:
        rel_trace_path = str(traces_json.relative_to(REPO_ROOT))
    except ValueError:
        rel_trace_path = traces_json.name
    report = {
        "spec": "SocInterconnect",
        "clean": {"status": "PASS", "seconds": clean_s, **clean_stats},
        "negativeControls": neg_results,
        "replayTraces": {
            "path": rel_trace_path,
            "traceCount": tmeta["traceCount"],
            "totalEvents": tmeta["totalEvents"],
            "seconds": tmeta["seconds"],
        },
    }
    report_path = work_dir / "tla_report.json"
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"[tla] PASS all TLA+ checks -> {report_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
