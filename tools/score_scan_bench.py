"""Score the phone's camera reader against tools/make_scan_bench.py truth.
    python tools/score_scan_bench.py BENCH_DIR/truth.json BENCH_DIR/out.json"""
import json, sys, collections
truth = json.load(open(sys.argv[1])); out = json.load(open(sys.argv[2]))
tp = fp = fn = 0; wrong = collections.Counter(); miss = collections.Counter(); by_layout = collections.defaultdict(lambda: [0, 0])
examples = []
for name, t in truth.items():
    o = out.get(name, {}).get("values", {}); src = out.get(name, {}).get("source", {})
    for k, v in t["values"].items():
        by_layout[t["layout"]][1] += 1
        if k not in o: fn += 1; miss[k] += 1; continue
        if abs(o[k] - v) <= max(1e-6, abs(v) * 0.006): tp += 1; by_layout[t["layout"]][0] += 1
        else:
            fp += 1; wrong[k] += 1
            examples.append(f"{name} {k}: truth {v} read {o[k]}  <- {src.get(k, '')[:90]}")
    for k in o:
        if k not in t["values"] and k not in ("age", "sex"): fp += 1; wrong["extra:" + k] += 1; examples.append(f"{name} extra {k}={o[k]} <- {src.get(k, '')[:90]}")
n = sum(len(t["values"]) for t in truth.values())
print(f"values {n}: right {tp} ({tp/n:.1%}), wrong {fp}, missed {fn} ({fn/n:.1%})")
print("by layout:", {l: f"{a}/{b} {a/b:.0%}" for l, (a, b) in sorted(by_layout.items())})
print("wrong:", wrong.most_common(12)); print("missed:", miss.most_common(12))
print("\n".join(examples[:int(sys.argv[3]) if len(sys.argv) > 3 else 25]))
