// "npm start": the Web App and the development pages together, until Ctrl+C. Arguments are passed on to ./run-web.sh.
import { spawn } from 'node:child_process'
import { connect } from 'node:net'
import { dirname, join } from 'node:path'
import { createInterface } from 'node:readline'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'

const HOST = '127.0.0.1'
const web = dirname(fileURLToPath(import.meta.url))
const root = dirname(web)
const args = process.argv.slice(2)
if (args.includes('--port')) {
  console.error('Name the port in OPEN_SUITE_PORT instead of --port, so that the pages find it too.')
  process.exit(2)
}

// Asked by connecting: on macOS, listening can succeed on a port that another program has on every address.
const taken = (port) => new Promise((resolve) => {
  const socket = connect(port, HOST)
  socket.once('connect', () => { socket.destroy(); resolve(true) })
  socket.once('error', () => resolve(false))
})

// The app would take the next free port for its proxy, and a browser set up for this one would go to the other program.
const named = args.indexOf('--proxy-port')
const proxyPort = named < 0 ? 8080 : Number(args[named + 1])
if (named < 0) args.push('--proxy-port', String(proxyPort))
if (proxyPort > 0 && proxyPort < 65536 && await taken(proxyPort)) {
  console.error(`Port ${proxyPort}, for the proxy, is in use. "lsof -nP -iTCP:${proxyPort} -sTCP:LISTEN" names the program: stop it, or choose another port with "npm start -- --proxy-port N".`)
  process.exit(1)
}

let port = Number(process.env.OPEN_SUITE_PORT ?? 8090)
if (!process.env.OPEN_SUITE_PORT) while (port === proxyPort || await taken(port)) port++
process.env.OPEN_SUITE_PORT = String(port) // vite.config.ts reads it

const pages = await createServer({ root: web, configFile: join(web, 'vite.config.ts') })
const pagesPort = pages.config.server.port
if (await taken(pagesPort)) {
  console.error(`Port ${pagesPort}, for the pages, is in use. Is "npm start" or "npm run dev" running already?`)
  process.exit(1)
}
const address = `http://${HOST}:${pagesPort}/`

if (!args.some((arg) => arg.endsWith('.osuite'))) args.unshift(join(root, 'work.osuite'))
const app = spawn(join(root, 'run-web.sh'), [...args, '--port', String(port), '--no-open'], {
  cwd: process.env.INIT_CWD ?? root,
  stdio: ['ignore', 'pipe', 'inherit'],
})
// The sign-in links it prints lead to its own pages; these are the ones to open here.
// The pages open with the first of them: a tab left open from before asks for the app at once.
let open = false
createInterface({ input: app.stdout }).on('line', async (line) => {
  const link = line.includes(`http://${HOST}:${port}/`)
  try { if (link && !open) { open = true; await pages.listen() } }
  catch (e) { console.error(`The pages could not start: ${e.message}`); app.kill('SIGTERM'); return }
  console.log(line.replace(`http://${HOST}:${port}/`, address))
})

// It saves the project before it stops, so wait for it.
let asked = false
for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP']) process.on(signal, () => { asked = true; app.kill('SIGTERM') })
const end = async (code) => { await pages.close(); process.exit(code) }
app.on('error', (e) => { console.error(`run-web.sh could not start: ${e.message}`); void end(1) })
app.on('close', (code) => void end(asked ? 0 : code ?? 1))
