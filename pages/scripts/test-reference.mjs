import { execFileSync } from 'node:child_process'
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import assert from 'node:assert/strict'

const dir = mkdtempSync(join(tmpdir(), 'feat-reference-'))
try {
  mkdirSync(join(dir, 'feat-cloud-aot'))
  const file = 'feat-cloud-aot/Example.java'
  writeFileSync(join(dir,file), `class Example {
    static final String PREFIX = "$.server.";
    public <T extends Number & Comparable<T>> Map<String, List<T[]>>
        read(@Tag("test") String... keys) throws IOException, CustomException {
      JSONPath.eval(config, PREFIX + "port");
      JSONPath.eval(config, key());
      return null;
    }
    private void hidden() {}
  }`)
  const out = execFileSync('java', [resolve('scripts/Reference.java')], {cwd:dir, input:file, encoding:'utf8'})
  for (const token of ['<T extends Number & Comparable<T>>', 'Map<String, List<T[]>>',
    '@Tag("test") String... keys', 'throws IOException, CustomException',
    'key\t' + file + '\tserver.port', 'dynamic\t' + file + '\tkey()']) assert(out.includes(token), out)
  assert(!out.includes('hidden'))
} finally {
  rmSync(dir, {recursive:true,force:true})
}
