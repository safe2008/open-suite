import { expect, test } from '@playwright/test'
import { spawn, type ChildProcess } from 'node:child_process'
import { mkdtempSync, rmSync } from 'node:fs'
import http from 'node:http'
import type { AddressInfo } from 'node:net'
import { tmpdir } from 'node:os'
import path from 'node:path'

// The real thing: the built jar, a real proxy and a site to visit. Needs ./test.sh and ./build.sh to have run; the
// tests' classes are there for the settings kept in memory, so a run never touches the user's own.
const root = path.resolve(import.meta.dirname, '../..')
const home = mkdtempSync(path.join(tmpdir(), 'open-suite-e2e-'))
const project = path.join(home, 'work.osuite')

let site: http.Server
let app: ChildProcess

async function freePort(): Promise<number> {
  const server = http.createServer().listen(0, '127.0.0.1')
  await new Promise((done) => server.once('listening', done))
  const { port } = server.address() as AddressInfo
  await new Promise((done) => server.close(done))
  return port
}

async function start(): Promise<{ link: string; proxyPort: number }> {
  const [port, proxyPort] = [await freePort(), await freePort()]
  const java = process.env.JAVA ?? path.join(root, 'jdk/bin/java')
  app = spawn(java, [
    `-Duser.home=${home}`,
    '-Dopensuite.test.inMemorySettings=true',
    '-Djava.util.prefs.PreferencesFactory=opensuite.testkit.MemoryPreferences',
    '-cp', [path.join(root, 'dist/opensuite.jar'), path.join(root, 'build-tests')].join(path.delimiter),
    'opensuite.web.WebMain', project, '--port', String(port), '--proxy-port', String(proxyPort), '--no-open',
  ])
  let said = ''
  app.stderr!.on('data', (d) => (said += d))
  const link = await new Promise<string>((found, fail) => {
    app.stdout!.on('data', (d) => {
      said += d
      const m = /Web App: (\S+)/.exec(said)
      if (m) found(m[1])
    })
    app.once('exit', () => fail(new Error(`Open Suite stopped:\n${said}`)))
  })
  return { link, proxyPort }
}

async function stop() {
  if (!app || app.exitCode !== null || app.signalCode !== null) return
  const gone = new Promise((done) => app.once('exit', done))
  app.kill('SIGTERM')
  await gone
}

function visit(proxyPort: number, target: string): Promise<void> {
  const { port } = site.address() as AddressInfo
  return new Promise((done, fail) => {
    http
      .get({ host: '127.0.0.1', port: proxyPort, path: `http://127.0.0.1:${port}${target}`, agent: false }, (res) => {
        res.resume().on('end', done)
      })
      .on('error', fail)
  })
}

test.beforeAll(async () => {
  site = http
    .createServer((req, res) => {
      res.statusCode = req.url === '/missing' ? 404 : 200
      res.setHeader('Content-Type', 'text/html')
      res.end(`<script>document.title='run'</script><p>page ${req.url}</p>`)
    })
    .listen(0, '127.0.0.1')
  await new Promise((done) => site.once('listening', done))
})

test.afterAll(async () => {
  await stop()
  site.close()
  rmSync(home, { recursive: true, force: true })
})

test('traffic through the proxy shows up live, can be read, and is there after a restart', async ({ page }) => {
  const refused: string[] = []
  page.on('console', (m) => m.type() === 'error' && refused.push(m.text()))

  const first = await start()
  await page.goto(first.link)
  await expect(page).toHaveURL(/\/$/)
  await expect(page.getByRole('status')).toHaveText('Live')
  await expect(page.getByText('No traffic yet.')).toBeVisible()

  // No reload from here on: the rows have to arrive by themselves.
  await visit(first.proxyPort, '/hello')
  await visit(first.proxyPort, '/missing')
  const rows = page.locator('tbody tr')
  await expect(rows).toHaveCount(2)
  await expect(rows.first()).toContainText('/missing')
  await expect(rows.first()).toContainText('404')

  await rows.nth(1).click()
  await expect(page.getByRole('region', { name: 'request' })).toContainText('GET /hello HTTP/1.1')
  await expect(page.getByRole('region', { name: 'response' })).toContainText("<script>document.title='run'</script>")
  await expect(page).toHaveTitle('Open Suite')

  await page.getByLabel('Status').selectOption('4')
  await expect(rows).toHaveCount(1)
  await page.getByLabel('Status').selectOption('')
  await page.getByLabel('Filter by address').fill('hello')
  await expect(rows).toHaveCount(1)
  await expect(rows.first()).toContainText('/hello')
  expect(refused).toEqual([])
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT })

  await stop()
  const second = await start()
  await page.goto(second.link)
  await expect(rows).toHaveCount(2)
})
