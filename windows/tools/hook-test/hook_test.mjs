// Test dello script di cattura del ticket Garmin in un ambiente finto (fetch/XHR simulati).
// Uso: node hook_test.mjs <cartella con hook-cef.js e hook-javafx.js> <prefisso CEF>
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

const [dir, prefix] = process.argv.slice(2);
let pass = 0, fail = 0;
const check = (c, m) => { console.log((c ? '   OK   ' : '   FAIL ') + m); c ? pass++ : fail++; };
const TICKET = 'ST-0123456789-abcdef';
const tick = () => new Promise(r => setTimeout(r, 10));

function makeEnv() {
  const delivered = [];
  const pageResponses = [];
  class FakeXHR {
    constructor() { this.listeners = []; }
    open(method, url) { this.url = url; }
    addEventListener(ev, fn) { if (ev === 'load') this.listeners.push(fn); }
    send() { this.responseText = env.nextBody; this.listeners.forEach(fn => fn()); }
  }
  const env = {
    nextBody: '',
    delivered,
    pageResponses,
    XMLHttpRequest: FakeXHR,
    JSON, String, Promise, Response, setTimeout,
    // fetch "di rete" originale: restituisce sempre env.nextBody
    fetch: async (input) => new Response(env.nextBody, { headers: { 'content-type': 'application/json' } }),
    cefQuery: (o) => { delivered.push({ via: 'cef', request: o.request }); o.onSuccess && o.onSuccess(''); },
    MW2G: { onServiceTicket: (t) => delivered.push({ via: 'javafx', ticket: t }) },
  };
  env.window = env;
  return vm.createContext(env);
}

async function suite(name, file, extract) {
  console.log('== ' + name);
  const code = fs.readFileSync(path.join(dir, file), 'utf8');
  const ctx = makeEnv();
  vm.runInContext(code, ctx);
  vm.runInContext(code, ctx); // iniettato due volte: deve restare uno solo

  // fetch login con stringa
  ctx.nextBody = JSON.stringify({ serviceTicketId: TICKET, customerMfaInfo: null });
  const r = await vm.runInContext("fetch('https://sso.garmin.com/mobile/api/login?clientId=X', {method:'POST'})", ctx);
  const pageText = await r.text();
  await tick();
  check(ctx.delivered.length === 1 && extract(ctx.delivered[0]) === TICKET, 'fetch login: ticket consegnato una sola volta (iniettato 2 volte)');
  check(pageText.includes(TICKET), 'la pagina riceve comunque la risposta intatta');

  // fetch con oggetto Request (args[0].url)
  ctx.nextBody = JSON.stringify({ serviceTicketId: TICKET + 'X' });
  await vm.runInContext("fetch({url: 'https://sso.garmin.com/mobile/api/mfa/verifyCode'})", ctx);
  await tick();
  check(ctx.delivered.length === 2 && extract(ctx.delivered[1]) === TICKET + 'X', 'fetch MFA con oggetto Request: consegnato');

  // altri URL ignorati
  ctx.nextBody = JSON.stringify({ serviceTicketId: 'ST-nonDeveArrivare1' });
  await vm.runInContext("fetch('https://sso.garmin.com/mobile/api/other')", ctx);
  await tick();
  check(ctx.delivered.length === 2, 'URL diverso dal login: ignorato');

  // login senza ticket (es. password errata) e risposta non JSON
  ctx.nextBody = JSON.stringify({ error: { message: 'bad credentials' } });
  await vm.runInContext("fetch('https://sso.garmin.com/mobile/api/login')", ctx);
  ctx.nextBody = '<html>Cloudflare</html>';
  await vm.runInContext("fetch('https://sso.garmin.com/mobile/api/login')", ctx);
  await tick();
  check(ctx.delivered.length === 2, 'login senza ticket o non JSON: nessuna consegna, nessun crash');

  // XHR
  ctx.nextBody = JSON.stringify({ serviceTicketId: TICKET + 'Y' });
  vm.runInContext("var x = new XMLHttpRequest(); x.open('POST', '/mobile/api/login'); x.send('{}');", ctx);
  await tick();
  check(ctx.delivered.length === 3 && extract(ctx.delivered[2]) === TICKET + 'Y', 'XHR login: consegnato');
}

await suite('Script JCEF', 'hook-cef.js', d => d.via === 'cef' && d.request.startsWith(prefix) ? d.request.slice(prefix.length) : null);
await suite('Script JavaFX', 'hook-javafx.js', d => d.via === 'javafx' ? d.ticket : null);

console.log(`\n${pass}/${pass + fail} controlli passati`);
process.exit(fail ? 1 : 0);
