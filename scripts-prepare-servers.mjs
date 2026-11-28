import { mkdir, readdir, readFile, writeFile, rm, copyFile } from 'node:fs/promises';
import path from 'node:path';

const root = process.cwd();
const source = path.join(root, 'servers');
const output = path.join(root, 'public', 'servers');
const types = { wireguard: 'wireguard', v2ray: 'v2ray' };
const supported = new Set(['.conf', '.txt', '.json', '.yaml', '.yml']);
const entries = [];
const warnings = [];
await rm(output, { recursive: true, force: true });
await mkdir(output, { recursive: true });

function validateWireGuard(text) {
  const required = ['PrivateKey', 'Address'];
  const peerRequired = ['PublicKey', 'Endpoint', 'AllowedIPs'];
  const missing = required.filter(key => !new RegExp('^\\s*' + key + '\\s*=', 'mi').test(text));
  const peer = text.split(/\\[Peer\\]/i).slice(1).join('\\n');
  if (!peer) missing.push('Peer section');
  else peerRequired.forEach(key => { if (!new RegExp('^\\s*' + key + '\\s*=', 'mi').test(peer)) missing.push('Peer.' + key); });
  return missing;
}
function inspectV2ray(text) {
  const lines = text.split(/\\r?\\n/).map(x => x.trim()).filter(Boolean);
  const uris = lines.filter(x => /^(vless|vmess|trojan|ss|ssr):\\/\\//i.test(x));
  const protocols = [...new Set(uris.map(x => x.split(':')[0].toLowerCase()))];
  let malformedVmess = 0;
  for (const uri of uris.filter(x => /^vmess:\/\//i.test(x))) {
    try {
      const encoded = uri.slice('vmess://'.length).split(/[?#]/)[0];
      const decoded = Buffer.from(encoded.replace(/-/g, '+').replace(/_/g, '/'), 'base64').toString('utf8');
      const obj = JSON.parse(decoded);
      if (!obj.add || !obj.port || !obj.id) malformedVmess++;
    } catch { malformedVmess++; }
  }
  return { profileCount: uris.length, protocols, malformedVmess };
}
async function walk(dir, base) {
  let items = [];
  try { items = await readdir(dir, { withFileTypes: true }); } catch { return; }
  for (const item of items) {
    if (item.name.startsWith('.')) continue;
    const full = path.join(dir, item.name);
    if (item.isDirectory()) { await walk(full, base); continue; }
    if (!item.isFile() || !supported.has(path.extname(item.name).toLowerCase())) continue;
    const rel = path.relative(base, full).split(path.sep).join('/');
    const dest = path.join(output, rel);
    await mkdir(path.dirname(dest), { recursive: true });
    await copyFile(full, dest);
    const data = await readFile(full, 'utf8');
    const folder = rel.split('/')[0];
    const entry = { type: types[folder] ?? 'unknown', path: rel, name: item.name, size: Buffer.byteLength(data), lines: data.split(/\\r?\\n/).length };
    if (folder === 'wireguard' && path.extname(item.name).toLowerCase() === '.conf') {
      entry.validation = validateWireGuard(data);
      entry.valid = entry.validation.length === 0;
      if (!entry.valid) warnings.push(rel + ': missing ' + entry.validation.join(', '));
    }
    if (folder === 'v2ray') Object.assign(entry, inspectV2ray(data));
    entries.push(entry);
  }
}
for (const folder of Object.keys(types)) await walk(path.join(source, folder), source);
const manifest = { version: 2, generatedAt: new Date().toISOString(), totals: { files: entries.length, wireguard: entries.filter(x => x.type === 'wireguard').length, v2ray: entries.filter(x => x.type === 'v2ray').length, v2rayProfiles: entries.filter(x => x.type === 'v2ray').reduce((n, x) => n + (x.profileCount ?? 0), 0), invalidWireGuard: entries.filter(x => x.type === 'wireguard' && x.valid === false).length }, files: entries, warnings };
await writeFile(path.join(output, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\\n');
console.log('Prepared ' + entries.length + ' local server file(s). WG: ' + manifest.totals.wireguard + ', V2Ray files: ' + manifest.totals.v2ray + ', URI profiles: ' + manifest.totals.v2rayProfiles);
if (warnings.length) console.warn('WireGuard validation warnings: ' + warnings.length);
