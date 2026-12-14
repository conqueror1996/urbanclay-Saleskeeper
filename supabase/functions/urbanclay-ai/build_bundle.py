"""Builds deploy-single-file.ts (paste-able into the Supabase dashboard editor) from core.ts + static.json + index.ts."""
import json
import pathlib
import re

here = pathlib.Path(__file__).parent
core = (here / "core.ts").read_text()
index = (here / "index.ts").read_text()
static = json.loads((here / "static.json").read_text())

head, rest = index.split('import {\n', 1)
_, body = rest.split('const st = STATIC as unknown as Static;\n', 1)
header = head.strip() + "\n"   # comments + supabase import

core_body = core.split("\n", 2)[2] if core.startswith("//") else core
core_body = re.sub(r"^export (type|function|const)", r"\1", core_body, flags=re.M)

out = (header + "\n// ---------------------------------------------------------------- shared logic\n" + core_body.strip() +
       "\n\n// ---------------------------------------------------------------- catalogue and playbook\n"
       "const st: Static = " + json.dumps(static, ensure_ascii=False) + ";\n" + body)
(here / "deploy-single-file.ts").write_text(out)
print(len(out), "chars")
