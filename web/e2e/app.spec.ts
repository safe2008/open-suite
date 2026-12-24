import { expect, test, type Page } from '@playwright/test'
import { spawn, type ChildProcess } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, rmSync } from 'node:fs'
import http from 'node:http'
import { createHash } from 'node:crypto'
import net, { type AddressInfo } from 'node:net'
import { tmpdir } from 'node:os'
import path from 'node:path'

// The real thing: the built jar, a real proxy and a site to visit. Needs ./test.sh and ./build.sh to have run; the
// tests' classes are there for the settings kept in memory, so a run never touches the user's own.
const root = path.resolve(import.meta.dirname, '../..')
const home = mkdtempSync(path.join(tmpdir(), 'open-suite-e2e-'))
/** Whether ./fetch-zap.sh and ./fetch-browser.sh have run here. */
const canScan = ['engine', 'browser/chromedriver'].every((needed) => existsSync(path.join(root, needed)))
/** Each test's own, which it opens again when it starts the app a second time. */
let project = ''

let site: http.Server
let app: ChildProcess

async function freePort(): Promise<number> {
  const server = http.createServer().listen(0, '127.0.0.1')
  await new Promise((done) => server.once('listening', done))
  const { port } = server.address() as AddressInfo
  await new Promise((done) => server.close(done))
  return port
}

async function start(on?: number): Promise<{ link: string; proxyPort: number }> {
  const [port, proxyPort] = [on ?? (await freePort()), await freePort()]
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

function visit(proxyPort: number, target: string): Promise<string> {
  const { port } = site.address() as AddressInfo
  return new Promise((done, fail) => {
    http
      .get({ host: '127.0.0.1', port: proxyPort, path: `http://127.0.0.1:${port}${target}`, agent: false }, (res) => {
        let body = ''
        res.on('data', (d) => (body += d)).on('end', () => done(body))
      })
      .on('error', fail)
  })
}

test.beforeAll(async () => {
  site = http
    .createServer((req, res) => {
      res.statusCode = req.url === '/missing' ? 404 : 200
      res.setHeader('Content-Type', 'text/html')
      const filler = req.url === '/large' ? 'x'.repeat(2 * 1024 * 1024) : ''
      res.end(`<script>document.title='run'</script>${filler}<p>page ${req.url}</p>`)
    })
    .listen(0, '127.0.0.1')
  await new Promise((done) => site.once('listening', done))
})

test.beforeEach(({}, { workerIndex, testId }) => {
  const folder = path.join(home, `${workerIndex}-${testId}`)
  mkdirSync(folder, { recursive: true })
  project = path.join(folder, 'work.osuite')
})
test.afterEach(stop)

test.afterAll(() => {
  site.close()
  rmSync(home, { recursive: true, force: true })
})

/** A tool's tab; some menus have the same name. */
const tool = (page: Page, name: string) => page.getByRole('navigation', { name: 'Tools' }).getByRole('button', { name })

test('traffic through the proxy shows up live, can be read, and is there after a restart', async ({ page }) => {
  const refused: string[] = []
  page.on('console', (m) => m.type() === 'error' && refused.push(m.text()))

  const first = await start()
  await page.goto(first.link)
  await expect(page).toHaveURL(/\/$/) // the link is out of the address
  await expect(page.getByText('Live', { exact: true })).toBeVisible()
  await expect(page.getByText('No traffic yet.')).toBeVisible()

  // No reload from here on: the rows have to arrive by themselves.
  await visit(first.proxyPort, '/hello')
  await visit(first.proxyPort, '/missing')
  const rows = page.locator('tbody tr')
  await expect(rows).toHaveCount(2)
  await expect(rows.first()).toContainText('/missing')
  await expect(rows.first()).toContainText('404')

  await rows.nth(1).click()
  await expect(page.getByRole('region', { name: 'Request' })).toContainText('GET /hello HTTP/1.1')
  await expect(page.getByRole('region', { name: 'Response' })).toContainText("<script>document.title='run'</script>")
  await expect(page).toHaveTitle('Open Suite')

  await page.getByLabel('Status').selectOption('4')
  await expect(rows).toHaveCount(1)
  await page.getByLabel('Status').selectOption('')
  await page.getByLabel('Filter by address').fill('hello')
  await expect(rows).toHaveCount(1)
  await expect(rows.first()).toContainText('/hello')
  expect(refused).toEqual([])

  await stop()
  const second = await start()
  await page.goto(second.link)
  await expect(rows).toHaveCount(2)
})

test('a request is held, edited in one tab and gone from the other', async ({ page, context }) => {
  const { link, proxyPort } = await start()
  await page.goto(link)
  await page.getByRole('button', { name: 'Intercept', exact: true }).click()
  await page.getByRole('button', { name: 'Intercept is off' }).click()
  await expect(page.getByRole('button', { name: 'Intercept is on' })).toBeVisible()
  const other = await context.newPage()
  await other.goto(new URL('/', link).href)
  await other.getByRole('button', { name: 'Intercept (on)' }).click()

  const answer = visit(proxyPort, '/secret')
  const second = visit(proxyPort, '/second')
  const held = page.getByRole('list', { name: 'Held messages' }).getByRole('listitem')
  await expect(held).toHaveCount(2)
  await expect(other.getByRole('list', { name: 'Held messages' }).getByRole('listitem')).toHaveCount(2)

  await held.filter({ hasText: '/secret' }).getByRole('button').click()
  const message = page.getByLabel('Message', { exact: true })
  await expect(message).toHaveValue(/^GET \/secret HTTP\/1\.1\nHost: /)
  await message.fill((await message.inputValue()).replace('/secret', '/changed'))
  // A draft outlives a look at another message and at another page.
  await held.filter({ hasText: '/second' }).getByRole('button').click()
  await page.getByRole('button', { name: 'HTTP history' }).click()
  await page.getByRole('button', { name: /^Intercept\s*2$/ }).click()
  await held.filter({ hasText: '/secret' }).getByRole('button').click()
  await expect(message).toHaveValue(/^GET \/changed /)
  await page.getByRole('button', { name: 'Forward edited' }).click()

  expect(await answer).toContain('page /changed')
  await expect(held).toHaveCount(1)
  await expect(other.getByRole('list', { name: 'Held messages' }).getByRole('listitem')).toHaveCount(1)
  await other.getByRole('button', { name: 'Forward all' }).click()
  expect(await second).toContain('page /second')
  await expect(page.getByText('Waiting for a request.')).toBeVisible()
})

test('the response in Repeater is copied whole, also when only its beginning is shown', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write'])
  const { link, proxyPort } = await start()
  await visit(proxyPort, '/item')
  await page.goto(link)
  await page.locator('tbody tr', { hasText: '/item' }).first().click()
  await page.getByRole('button', { name: 'Send to Repeater' }).click()

  const request = page.getByLabel('Request to send')
  const response = page.locator('.exchange').getByRole('region', { name: 'Response' })
  const copy = response.getByRole('button', { name: 'Copy', exact: true })
  const copied = response.getByRole('button', { name: 'Copied' })
  await expect(response).toContainText('Not sent yet.')
  await expect(copy).toHaveCount(0)

  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(response).toContainText('page /item')
  if (process.env.SHOT) await response.screenshot({ path: process.env.SHOT })
  await copy.click()
  await expect(copied).toBeVisible()
  const text = await page.evaluate(() => navigator.clipboard.readText())
  expect(text).toMatch(/^HTTP\/1\.1 200 OK\r?\n/)
  expect(text).toMatch(/<p>page \/item<\/p>$/)

  // Another response has not been copied yet.
  await request.fill((await request.inputValue()).replace('/item', '/large'))
  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(response.getByRole('button', { name: /^Show all/ })).toBeVisible()
  await copy.click()
  await expect(copied).toBeVisible()
  expect(await page.evaluate(() => navigator.clipboard.readText())).toMatch(/<p>page \/large<\/p>$/)
})

test('a request is repeated with an edit, in step with another window, and kept', async ({ page, context }) => {
  const first = await start()
  await visit(first.proxyPort, '/item')
  await page.goto(first.link)
  await page.locator('tbody tr', { hasText: '/item' }).first().click()
  await page.getByRole('button', { name: 'Send to Repeater' }).click()

  const request = page.getByLabel('Request to send')
  const result = page.getByLabel('Result')
  const response = page.locator('.exchange').getByRole('region', { name: 'Response' })
  await expect(request).toHaveValue(/^GET \/item HTTP\/1\.1\n/)
  // Sent at once after typing: what goes out has to be what is on the screen.
  await request.fill((await request.inputValue()).replace('/item', '/other'))
  await request.press('Control+Enter')
  await expect(result).toContainText('Done')
  await expect(response).toContainText('page /other')

  const second = await context.newPage()
  await second.goto(new URL('/', first.link).href)
  await tool(second, 'Repeater').click()
  await expect(second.getByLabel('Request to send')).toHaveValue(/^GET \/other /)
  await second.getByLabel('Request to send').fill('GET /missing HTTP/1.1\nHost: x\n\n')
  await expect(request).toHaveValue(/^GET \/missing /)
  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(response).toContainText('404 Not Found')
  await expect(second.locator('.exchange').getByRole('region', { name: 'Response' })).toContainText('404 Not Found')

  await page.getByRole('button', { name: 'Tab settings' }).click()
  await page.getByLabel('Tab name').fill('lookup')
  await page.getByLabel('Tab name').press('Enter')
  await expect(page.getByRole('button', { name: 'lookup' })).toBeVisible()
  await page.keyboard.press('Escape')
  await page.getByLabel('Target').fill('not a target')
  await page.getByLabel('Target').press('Enter')
  await expect(page.getByRole('alert')).toContainText('Write the target as')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT })

  await stop()
  const again = await start()
  await page.goto(again.link)
  await tool(page, 'Repeater').click()
  await page.getByRole('button', { name: 'lookup' }).click()
  await expect(request).toHaveValue(/^GET \/missing /)
  await expect(response).toContainText('404 Not Found')
})

test("the frame is the desktop's: menus, tabs, themes and the status bar", async ({ page }) => {
  const refused: string[] = []
  page.on('console', (m) => m.type() === 'error' && refused.push(m.text()))
  const { link } = await start()
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto(link)
  await expect(page.getByRole('navigation', { name: 'Tools' }).getByRole('button')).toHaveText([
    'Dashboard', 'Target', 'Proxy', 'Intruder', 'Repeater', 'Collaborator', 'Sequencer', 'Decoder', 'Comparer',
    'Logger', 'Organizer', 'Agents', 'Locator', 'Extensions', 'Discover',
  ])
  await expect(page.getByText(/^Memory: [\d.]+[MG]B of [\d.]+GB/)).toBeVisible()

  await tool(page, 'Discover').click()
  await page.reload()
  await expect(page.getByRole('heading', { name: 'Getting started' })).toBeVisible()
  await page.getByRole('button', { name: 'All issues' }).click()
  await expect(page.getByRole('region', { name: 'All issues' })).toContainText('No issues were found.')

  const back = () => page.evaluate(() => getComputedStyle(document.documentElement).backgroundColor)
  expect(await back()).toBe('rgb(43, 43, 43)')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-frame.png') })
  await page.getByRole('button', { name: 'View', exact: true }).click()
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-menu.png') })
  await page.getByRole('menuitemradio', { name: 'Light theme' }).click()
  expect(await back()).toBe('rgb(255, 255, 255)')
  await page.reload()
  expect(await back()).toBe('rgb(255, 255, 255)')

  // By keyboard: the first thing that can be chosen has the focus, and Escape gives it back.
  await page.getByRole('button', { name: 'Open Suite', exact: true }).press('Enter')
  await expect(page.getByRole('menuitem', { name: 'Settings' })).toBeFocused()
  await expect(page.getByRole('menuitem', { name: 'Search' })).toHaveAttribute('aria-disabled', 'true')
  await page.keyboard.press('Escape')
  await expect(page.getByRole('button', { name: 'Open Suite', exact: true })).toBeFocused()
  expect(refused).toEqual([])
})

test('more tabs than a browser has connections all keep working', async ({ page, context }) => {
  const { link, proxyPort } = await start()
  await page.goto(link)
  await expect(page.getByText('Live', { exact: true })).toBeVisible()
  expect(await context.cookies()).toEqual([]) // one would be sent to every port of this computer
  const others = []
  for (let i = 0; i < 7; i++) {
    const other = await context.newPage()
    await other.goto(new URL('/', link).href)
    others.push(other)
  }
  const last = others.at(-1)!
  await expect(last.getByText('Live', { exact: true })).toBeVisible()
  await visit(proxyPort, '/for-everyone')
  for (const tab of [page, ...others]) await expect(tab.locator('tbody tr', { hasText: '/for-everyone' }).first()).toBeVisible()

  // The first tab was the one reading for all; another has to take over.
  await page.close()
  await visit(proxyPort, '/after-it-closed')
  await expect(last.locator('tbody tr', { hasText: '/after-it-closed' }).first()).toBeVisible()
})

test('a chosen item stays open while newer traffic pushes it out of the list', async ({ page }) => {
  const { link, proxyPort } = await start()
  await visit(proxyPort, '/chosen')
  await page.goto(link)
  await page.locator('tbody tr', { hasText: '/chosen' }).first().click()
  await page.getByLabel('Filter by address').fill('nothing-like-it')
  await expect(page.locator('tbody tr')).toHaveCount(0)
  await expect(page.getByRole('region', { name: 'Request' })).toContainText('GET /chosen')
})

test('the site map fills as traffic passes, and a site in it is put in scope', async ({ page }) => {
  const { link, proxyPort } = await start()
  await page.goto(link)
  await tool(page, 'Target').click()
  await expect(page.getByText('Sites appear here as the proxy sees them.')).toBeVisible()
  await visit(proxyPort, '/area/one')
  await visit(proxyPort, '/area/two')

  const tree = page.getByRole('tree', { name: 'Site map' })
  const host = tree.getByRole('treeitem', { name: /^.?http:\/\/127\.0\.0\.1/ })
  await host.click()
  await tree.press('ArrowRight')
  const area = tree.getByRole('treeitem', { name: 'area' })
  await area.dblclick()
  await expect(tree.getByRole('treeitem')).toHaveCount(4)
  await page.locator('.contents tbody tr', { hasText: '/area/two' }).click()
  await expect(page.locator('.contents').getByRole('region', { name: 'Response' })).toContainText('page /area/two')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-target.png') })

  await page.getByRole('button', { name: 'Add to scope' }).click()
  await expect(host).toContainText('in scope')
  await page.getByRole('button', { name: 'Scope', exact: true }).click()
  await expect(page.getByRole('region', { name: 'Include in scope' }).getByRole('listitem')).toContainText('/area')
  await page.getByLabel('Address to exclude').fill('not an address')
  await page.getByLabel('Address to exclude').press('Enter')
  await expect(page.getByRole('alert')).toContainText('Write an address')

  await tool(page, 'Repeater').click()
  await tool(page, 'Target').click()
  await expect(page.getByRole('region', { name: 'Include in scope' })).toBeVisible()
})

test('a right click on a site opens, copies, saves and deletes what is in it', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write'])
  const { link, proxyPort } = await start()
  await visit(proxyPort, '/area/one')
  await visit(proxyPort, '/area/two')
  await page.goto(link)
  await tool(page, 'Target').click()
  const lines = page.getByRole('tree', { name: 'Site map' }).getByRole('treeitem')
  const host = lines.first()
  const choose = async (...names: (string | RegExp)[]) => {
    await host.click({ button: 'right' })
    for (const name of names) await page.getByRole('menuitem', { name }).click()
  }
  await choose('Expand branch')
  await expect(lines).toHaveCount(4)
  await host.click({ button: 'right' })
  await expect(page.getByRole('menu')).toContainText(/http:\/\/127\.0\.0\.1:\d+\//)
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-sitemenu.png') })
  await page.keyboard.press('Escape')
  await expect(page.getByRole('menu')).toHaveCount(0)

  await choose('Add to scope')
  await expect(host).toContainText('in scope')
  await choose('Copy URLs in this host')
  await expect(page.getByRole('status').filter({ hasText: 'Copied addresses: 2.' })).toBeVisible()
  expect(await page.evaluate(() => navigator.clipboard.readText())).toMatch(/\/area\/one\nhttp.*\/area\/two$/)
  const saving = page.waitForEvent('download')
  await choose('Save items')
  expect((await saving).suggestedFilename()).toBe('open-suite-items-127.0.0.1.xml')
  await choose(/^Scan$/)
  const dialog = page.getByRole('dialog', { name: 'New scan' })
  await expect(dialog.getByLabel(/Addresses to scan/)).toHaveValue(/^http:\/\/127\.0\.0\.1:\d+\/$/)
  await dialog.getByRole('button', { name: 'Cancel' }).click()

  if (canScan) {
    await choose('Passively scan this host')
    const card = page.getByRole('region', { name: 'Tasks' }).getByRole('listitem').filter({ hasText: 'Passive scan of 2 requests' })
    await expect(card).toContainText('Finished', { timeout: 45_000 })
    await tool(page, 'Target').click()
  }
  await choose('Delete host', 'Take this host out of the map?')
  await expect(lines).toHaveCount(0)
})

test('several items of the history are marked, sent and deleted from its menu', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write'])
  const { link, proxyPort } = await start()
  for (const path of ['/a', '/b', '/c', '/d']) await visit(proxyPort, path)
  await page.goto(link)
  const rows = page.locator('tbody tr:visible')
  const chosen = page.locator('tbody tr[aria-selected=true]:visible')
  await rows.nth(1).click()
  await rows.nth(3).click({ modifiers: ['Shift'] })
  await expect(chosen).toHaveCount(3)
  await rows.nth(2).click({ modifiers: ['ControlOrMeta'] })
  await expect(chosen).toHaveCount(2)

  const choose = async (...names: string[]) => {
    await chosen.first().click({ button: 'right' })
    for (const name of names) await page.getByRole('menuitem', { name, exact: true }).click()
  }
  await choose('Copy selected URLs')
  await expect(page.getByRole('status').filter({ hasText: 'Copied addresses: 2.' })).toBeVisible()
  expect(await page.evaluate(() => navigator.clipboard.readText())).toMatch(/\/c\nhttp.*\/a$/)
  await choose('Highlight', 'Red')
  await expect(page.locator('tr[data-highlight=red]')).toHaveCount(2)
  await choose('Add notes')
  await page.getByRole('dialog', { name: 'Notes' }).getByRole('textbox').fill('look here')
  await page.getByRole('dialog', { name: 'Notes' }).getByRole('button', { name: 'Save' }).click()
  await expect(rows.filter({ hasText: 'look here' })).toHaveCount(2)
  await chosen.first().click({ button: 'right' })
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-historymenu.png') })
  await page.keyboard.press('Escape')
  await choose('Send to Decoder')
  await tool(page, 'Decoder').click()
  await expect(page.getByLabel('Data to decode or encode')).toHaveValue(/^GET \/c /)
  await tool(page, 'Proxy').click()
  await choose('Send to Repeater')
  await expect(page.getByRole('group', { name: 'Repeater tabs' }).locator('.tab')).toHaveCount(2)
  await tool(page, 'Proxy').click()

  // One that is not chosen is chosen by the click, and the others no longer are.
  await rows.nth(0).click({ button: 'right' })
  await expect(chosen).toHaveCount(1)
  await page.getByRole('menuitem', { name: 'Delete item' }).click()
  await expect(rows).toHaveCount(4)
  await page.getByRole('menuitem', { name: 'Delete 1 item for good?' }).click()
  await expect(rows).toHaveCount(3)
  await rows.nth(0).click({ button: 'right' })
  await page.getByRole('menuitem', { name: 'Clear history' }).click()
  await page.getByRole('menuitem', { name: 'Clear the entire history for good?' }).click()
  await expect(rows).toHaveCount(0)
})

test('an item is set aside with notes, and the Logger shows what every tool sent', async ({ page }) => {
  const { link, proxyPort } = await start()
  await visit(proxyPort, '/set-aside')
  await page.goto(link)
  await page.locator('tbody tr', { hasText: '/set-aside' }).first().click()
  await page.getByRole('button', { name: 'Send to Organizer' }).click()
  await expect(page.getByRole('button', { name: 'In the Organizer' })).toBeDisabled()

  await tool(page, 'Organizer').click()
  await expect(page.getByLabel('Search the Organizer')).toBeVisible()
  const row = page.locator('tbody tr:visible', { hasText: '/set-aside' }).last()
  await row.click()
  await page.getByLabel('Notes').fill('check the token')
  await page.getByLabel('Notes').press('Enter')
  await page.getByLabel('Status of this item').selectOption('In progress')
  await expect(row).toContainText('In progress')
  await expect(row).toContainText('check the token')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-organizer.png') })
  await page.locator('.contents:visible').getByRole('button', { name: 'Send to Repeater' }).click()
  await expect(page.getByLabel('Request to send')).toHaveValue(/^GET \/set-aside /)
  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(page.getByLabel('Result')).toContainText('Done')

  await tool(page, 'Logger').click()
  await expect(page.getByLabel('Tool', { exact: true })).toBeVisible()
  await expect(page.locator('tbody tr:visible', { hasText: 'repeater' }).first()).toContainText('/set-aside')
  await page.getByLabel('Tool', { exact: true }).selectOption('proxy')
  await expect(page.locator('tbody tr:visible', { hasText: 'repeater' })).toHaveCount(0)
})

test('the Dashboard has the two live tasks, and says what a scan needs', async ({ page }) => {
  const { link, proxyPort } = await start()
  await page.goto(link)
  await tool(page, 'Dashboard').click()
  const cards = page.getByRole('region', { name: 'Tasks' }).getByRole('listitem')
  await expect(cards).toHaveCount(2)
  await visit(proxyPort, '/crawled')
  // The newest first, as in the desktop.
  const [audit, crawl] = [cards.nth(0), cards.nth(1)]
  const details = page.getByRole('region', { name: 'Task details' })
  await crawl.getByRole('button', { name: /Live passive crawl/ }).click()
  await expect(details.getByRole('region', { name: 'Task progress' })).toContainText(/Site map items added:[1-9]/)

  await audit.getByRole('button', { name: /Live audit/ }).click()
  await expect(details.getByRole('region', { name: 'Task configuration' })).toContainText('Proxy (all traffic)')
  await audit.getByRole('switch', { name: 'Capturing' }).click()
  await expect(details.getByRole('switch', { name: 'Capturing' })).not.toBeChecked()
  await details.getByRole('button', { name: 'Event log' }).click()
  await expect(details).toContainText('Capture paused')
  await details.getByRole('button', { name: 'Info' }).click()
  await expect(details).toContainText('No events to show.')
  await audit.getByRole('button', { name: 'Resume' }).click()
  await expect(audit.getByRole('switch', { name: 'Capturing' })).toBeChecked()
  for (const name of ['Audit items', 'Issues', 'Logger', 'Audit log', 'Summary']) await details.getByRole('navigation').getByRole('button', { name, exact: true }).click()
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-dashboard.png') })

  await page.getByRole('region', { name: 'Tasks' }).getByText('Filter').click()
  await page.getByRole('group', { name: 'Kind' }).getByRole('button', { name: 'Live task' }).click()
  await expect(cards).toHaveCount(0)
  await page.getByRole('group', { name: 'Kind' }).getByRole('button', { name: 'Live task' }).click()
  await page.getByRole('region', { name: 'Tasks' }).getByText('Filter').click()

  if (!canScan) await expect(page.getByRole('alert')).toContainText(/\.\/fetch-(zap|browser)\.sh/)
  await page.getByRole('button', { name: 'New scan' }).click()
  const dialog = page.getByRole('dialog', { name: 'New scan' })
  await dialog.getByLabel(/Addresses to scan/).fill('shop.test')
  await dialog.getByRole('button', { name: 'Start scan' }).click()
  await expect(dialog.getByRole('alert')).toContainText('Use the form https://host/path')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-newscan.png') })
  await dialog.getByRole('button', { name: 'Cancel' }).click()
  await expect(dialog).toHaveCount(0)

  await crawl.getByRole('button', { name: 'More' }).click()
  await page.getByRole('menuitem', { name: 'Delete' }).click()
  await page.getByRole('menuitem', { name: 'Stop and delete?' }).click()
  await expect(cards).toHaveCount(1)
})

test('data is decoded step by step, and two messages are compared', async ({ page }) => {
  const { link, proxyPort } = await start()
  await visit(proxyPort, '/one')
  await visit(proxyPort, '/two')
  await page.goto(link)
  await tool(page, 'Decoder').click()
  const input = page.getByRole('region', { name: 'Input' })
  await input.getByLabel('Data to decode or encode').fill('aGVsbG8gd29ybGQ%3D')
  await input.getByRole('button', { name: 'Smart decode' }).click()
  const plain = page.getByLabel('Result, decoded as base64')
  await expect(plain).toHaveValue('hello world')
  await page.getByRole('region', { name: 'Decoded as base64' }).getByLabel('Hash').selectOption('SHA-1')
  await expect(page.getByLabel('Result, hashed with SHA-1')).toHaveValue(/^00000000 {2}2a ae 6c 35/)
  // What follows is made again when the text changes.
  await input.getByLabel('Data to decode or encode').fill('Ynll')
  await expect(plain).toHaveValue('bye')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-decoder.png') })

  await tool(page, 'Proxy').click()
  for (const path of ['/one', '/two']) {
    await page.locator('tbody tr:visible', { hasText: path }).click()
    await expect(page.locator('.message:visible').first()).toContainText(`GET ${path}`)
    await page.locator('.message:visible').first().getByRole('button', { name: 'Send to Comparer' }).click()
    await expect(page.getByRole('button', { name: 'In the Comparer' })).toBeVisible()
  }
  await tool(page, 'Comparer').click()
  const comparison = page.getByRole('region', { name: 'Comparison' })
  await expect(comparison.getByRole('status')).toContainText('1 difference.')
  await expect(comparison.locator('.message mark').first()).toHaveText('/one')
  await expect(comparison.locator('.message mark', { hasText: '/two' })).toHaveCount(1)
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-comparer.png') })
})

test('a request is marked and attacked with a list of payloads', async ({ page }) => {
  const { link, proxyPort } = await start()
  await visit(proxyPort, '/item/1')
  await page.goto(link)
  await page.locator('tbody tr', { hasText: '/item/1' }).first().click()
  await page.getByRole('button', { name: 'Send to Intruder' }).click()
  await expect(page.getByRole('button', { name: 'In the Intruder' })).toBeVisible()
  await tool(page, 'Intruder').click()

  const request = page.getByLabel('Request with positions')
  await expect(request).toHaveValue(/^GET \/item\/1 HTTP/)
  await request.evaluate((box: HTMLTextAreaElement) => box.setSelectionRange(10, 11))
  await page.getByRole('button', { name: /^Add/ }).click()
  await expect(request).toHaveValue(/^GET \/item\/\u00a71\u00a7 HTTP/)
  const go = page.getByRole('button', { name: 'Start attack' })
  await go.click()
  await expect(page.getByRole('alert')).toContainText('Payload set 1 is empty')

  // The Payloads panel is open; its position editor takes the list.
  const payloads = page.getByRole('complementary', { name: 'Payloads' })
  await payloads.getByLabel('Payloads, this position').fill('red\ngreen\nblue\n')
  await expect(payloads.getByText('Payload count:')).toBeVisible()

  // Settings panel: flag the responses that mention green, which adds a result column.
  await page.getByRole('group', { name: 'Attack panels' }).getByRole('button', { name: 'Settings' }).click()
  const settings = page.getByRole('complementary', { name: 'Settings' })
  await settings.getByLabel('Flag responses matching these expressions').check()
  await settings.getByLabel('Grep match expressions').fill('green')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-intruder.png') })
  await go.click()

  await expect(page.getByText('Finished, 3 of 3')).toBeVisible()
  await page.getByRole('button', { name: 'Payload', exact: true }).click()
  const rows = page.locator('tbody tr:visible')
  await expect(rows).toHaveText([/blue/, /green/, /red/])
  // The green row is flagged in the grep column, the others are not.
  await expect(rows.filter({ hasText: 'green' }).locator('td.flag')).toHaveText('✓')
  await expect(rows.filter({ hasText: 'blue' }).locator('td.flag')).toHaveText('')
  await rows.nth(1).click()
  await expect(page.getByRole('region', { name: 'Response' }).last()).toContainText('page /item/green')
  await expect(page.getByRole('region', { name: 'Request' }).last()).toHaveText(/GET \/item\/green HTTP\/1\.1\s+Host: \S+\s+Connection: close\s*$/)
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-attack.png') })
})

/** Opens a WebSocket through the proxy, says one short thing and gives what came back. */
function talk(proxyPort: number, text: string): Promise<string> {
  const { port } = site.address() as AddressInfo
  return new Promise((done, fail) => {
    const socket = net.connect(proxyPort, '127.0.0.1', () =>
      socket.write(
        `GET http://127.0.0.1:${port}/talk HTTP/1.1\r\nHost: 127.0.0.1:${port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n`,
      ),
    )
    let got = Buffer.alloc(0)
    let asked = false
    socket.on('error', fail).on('data', (d) => {
      got = Buffer.concat([got, d])
      const head = got.indexOf('\r\n\r\n')
      if (head < 0) return
      if (!asked) {
        asked = true
        // A mask of zeros leaves the text as it is.
        socket.write(Buffer.concat([Buffer.from([0x81, 0x80 | text.length, 0, 0, 0, 0]), Buffer.from(text)]))
      }
      const frame = got.subarray(head + 4)
      if (frame.length < 2 || frame.length < 2 + frame[1]) return
      done(frame.subarray(2, 2 + frame[1]).toString())
      socket.destroy()
    })
  })
}

test('the proxy follows its rules and listeners, and shows WebSocket messages', async ({ page }) => {
  const { link, proxyPort } = await start()
  // The site answers each message with the same text after "heard ".
  const upgraded = (req: http.IncomingMessage, socket: import('node:stream').Duplex) => {
    const accept = createHash('sha1').update(`${req.headers['sec-websocket-key']}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest('base64')
    socket.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`)
    socket.on('error', () => {}).once('data', (d: Buffer) => {
      const [mask, text] = [d.subarray(2, 6), d.subarray(6)]
      const heard = Buffer.concat([Buffer.from('heard '), text.map((b, i) => b ^ mask[i % 4])])
      socket.write(Buffer.concat([Buffer.from([0x81, heard.length]), heard]))
    })
  }
  site.on('upgrade', upgraded)
  try {
    await page.goto(link)
    await page.getByRole('button', { name: 'Match and replace', exact: true }).click()
    const rules = page.getByRole('region', { name: 'WebSocket match and replace rules' })
    await rules.getByRole('button', { name: 'Add rule' }).click()
    await rules.getByRole('button', { name: 'Save rule' }).click()
    await expect(rules.getByRole('alert')).toContainText('Write what to match')
    await rules.getByRole('textbox', { name: 'Match', exact: true }).fill('red')
    await rules.getByRole('textbox', { name: 'Replace' }).fill('blue')
    await rules.getByLabel('Item').selectOption('Client to server')
    await rules.getByRole('button', { name: 'Save rule' }).click()
    await expect(rules.locator('tbody tr')).toHaveCount(1)
    if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-rules.png') })
    expect(await talk(proxyPort, 'red car')).toBe('heard blue car')

    await page.getByRole('button', { name: 'WebSockets history' }).click()
    const messages = page.locator('tbody tr:visible')
    await expect(messages).toHaveText([/To client.*heard blue car/, /To server.*edited.*blue car/])
    await messages.first().click()
    await expect(page.getByRole('region', { name: 'Message' }).last()).toContainText('heard blue car')
    if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-websockets.png') })

    await page.getByRole('button', { name: 'Proxy settings' }).click()
    const listeners = page.getByRole('region', { name: 'Proxy listeners' })
    const second = await freePort()
    await listeners.getByLabel('Port').fill(String(second))
    await listeners.getByRole('button', { name: 'Add listener' }).click()
    await expect(listeners.getByRole('listitem')).toHaveCount(2)
    expect(await visit(second, '/second')).toContain('page /second')
    await listeners.getByLabel(`127.0.0.1:${second}`, { exact: true }).click()
    await expect(listeners.getByRole('listitem').last()).toContainText('Stopped')
    await expect(visit(second, '/second')).rejects.toThrow()

    // Only what this rule names is held.
    const held = page.getByRole('region', { name: 'Request interception rules' })
    await held.getByRole('button', { name: 'Edit rule 1' }).click()
    await held.getByLabel('Match type').selectOption('URL')
    await held.getByLabel('Condition').fill('/stop')
    await held.getByRole('button', { name: 'Save rule' }).click()
    await expect(held.locator('tbody tr').first()).toContainText('/stop')
    if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-proxysettings.png') })
    await page.getByRole('button', { name: /^Intercept( |$)/ }).click()
    await page.getByRole('button', { name: /intercept is off/i }).click()
    expect(await visit(proxyPort, '/go')).toContain('page /go')
    const stopped = visit(proxyPort, '/stop')
    await expect(page.getByRole('textbox', { name: 'Message', exact: true })).toHaveValue(/^GET \/stop/)
    await page.getByRole('button', { name: 'Forward', exact: true }).click()
    expect(await stopped).toContain('page /stop')
  } finally {
    site.off('upgrade', upgraded)
  }
})

test('repeater goes back through its sends and keeps tabs in groups', async ({ page }) => {
  const { link, proxyPort } = await start()
  await visit(proxyPort, '/first')
  await page.goto(link)
  await page.locator('tbody tr', { hasText: '/first' }).first().click()
  await page.getByRole('button', { name: 'Send to Repeater' }).click()
  await tool(page, 'Repeater').click()
  const request = page.getByLabel('Request to send')
  const response = page.getByRole('region', { name: 'Response' }).last()
  const send = page.getByRole('button', { name: 'Send', exact: true })
  await expect(request).toHaveValue(/^GET \/first/)
  await send.click()
  await expect(response).toContainText('page /first')
  await request.fill((await request.inputValue()).replace('/first', '/second'))
  await send.click()
  await expect(response).toContainText('page /second')
  // Typed and not sent, and the page is left for an older send before it is saved.
  await request.fill((await request.inputValue()).replace('/second', '/third'))
  await page.getByRole('button', { name: 'Previous send' }).click()
  await expect(request).toHaveValue(/^GET \/second/)
  await page.getByRole('button', { name: 'Previous send' }).click()
  await expect(request).toHaveValue(/^GET \/first/)
  await expect(response).toContainText('page /first')
  await expect(page.getByLabel('Send shown')).toHaveText('1/3')
  await page.getByRole('button', { name: 'Next send' }).click()
  await expect(request).toHaveValue(/^GET \/second/)
  await page.getByRole('button', { name: 'Next send' }).click()
  await expect(request).toHaveValue(/^GET \/third/)

  await page.getByRole('button', { name: 'Tab settings' }).click()
  await page.getByRole('combobox', { name: 'Group' }).fill('logins')
  await page.keyboard.press('Enter')
  const group = page.getByRole('group', { name: 'Group logins' })
  await expect(group.locator('.tab')).toHaveCount(1)
  await page.getByRole('button', { name: 'New tab' }).click()
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-groups.png') })
  await group.getByRole('button', { name: /logins/ }).click()
  await expect(group.getByRole('button')).toHaveCount(1)
  await expect(group).toContainText('1')
})

test('Repeater shows a message laid out, raw, in hex and rendered, searches it and takes it apart', async ({ page }) => {
  const { link, proxyPort } = await start()
  await visit(proxyPort, '/item?q=a%20b')
  await page.setViewportSize({ width: 1440, height: 860 })
  await page.goto(link)
  await page.locator('tbody tr', { hasText: '/item' }).first().click()
  await page.getByRole('button', { name: 'Send to Repeater' }).click()
  const request = page.getByRole('region', { name: 'Request', exact: true }).last()
  const response = page.locator('.exchange').getByRole('region', { name: 'Response' })
  const text = page.getByLabel('Request to send')
  await expect(text).toHaveValue(/^GET \/item/)

  // The text box has to lie exactly over the coloured lines, also where a long line breaks.
  await text.fill(`GET /item?q=a%20b HTTP/1.1\nHost: x\nCookie: a=1; long=${'word-and more '.repeat(40)}${'x'.repeat(300)}\n\n`)
  const heights = () => text.evaluate((box: HTMLTextAreaElement) => {
    const lines = box.parentElement!.querySelector('pre')!.scrollHeight
    const shown = box.style.height
    box.style.height = '0'
    const typed = box.scrollHeight
    box.style.height = shown
    return [typed, lines]
  })
  const [typed, lines] = await heights()
  expect(typed).toBe(lines)
  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(response).toContainText('page /item')
  await expect(page.getByLabel('Result')).toContainText(/Done.*bytes \| [\d,]+ millis/)

  await response.getByLabel('Search the response').fill('PAGE')
  await expect(response.getByText(/1 of \d+ highlights?/)).toBeVisible()
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-repeater.png') })
  await response.getByRole('button', { name: 'Hex' }).click()
  await expect(response).toContainText('00000000  48 54 54 50')
  await response.getByRole('button', { name: 'Render' }).click()
  await expect(response.frameLocator('iframe').locator('body')).toContainText('page /item')
  await response.getByRole('button', { name: 'Raw' }).click()
  await response.getByRole('button', { name: 'Show line endings' }).click()
  await expect(response.locator('[data-ending="\\\\r\\\\n"]').first()).toBeVisible()

  const inspector = page.getByRole('complementary', { name: 'Inspector' })
  await expect(inspector.getByRole('button', { name: 'Request cookies 2' })).toBeVisible()
  await inspector.getByRole('button', { name: /^Request query parameters/ }).click()
  await expect(inspector).toContainText('Decoded: a b')
  await inspector.getByLabel('q, request query parameters').fill('new')
  await inspector.getByLabel('q, request query parameters').press('Enter')
  await expect(text).toHaveValue(/^GET \/item\?q=new HTTP/)
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-inspector.png') })

  if (process.env.SHOT) {
    await page.evaluate(() => (document.documentElement.dataset.theme = 'light'))
    await page.screenshot({ path: process.env.SHOT.replace('.png', '-light.png') })
    await page.evaluate(() => (document.documentElement.dataset.theme = 'dark'))
  }

  await page.getByRole('button', { name: 'One at a time' }).click()
  await expect(response).toHaveCount(0)
  await expect(request).toBeVisible()
  await page.getByRole('group', { name: 'Message shown' }).getByRole('button', { name: 'Response' }).click()
  await expect(response).toBeVisible()
  await page.getByRole('button', { name: 'One above the other' }).click()
  await page.getByRole('button', { name: 'Inspector', exact: true }).click()
  await expect(inspector).toHaveCount(0)
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-rows.png') })
  await page.setViewportSize({ width: 375, height: 740 })
  await page.getByRole('button', { name: 'Inspector', exact: true }).click()
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-narrow.png') })
})

test('tokens are analysed, traffic is searched, and the Collaborator says where it would register', async ({ page }) => {
  const { link, proxyPort } = await start()
  await visit(proxyPort, '/hay')
  await visit(proxyPort, '/needle')
  await page.goto(link)
  await tool(page, 'Sequencer').click()
  await page.getByLabel('Tokens, one to a line').fill(Array.from({ length: 200 }, (_, i) => createHash('sha1').update(String(i)).digest('hex')).join('\n'))
  await expect(page.getByText('200 tokens')).toBeVisible()
  await page.getByRole('button', { name: 'Analyze now' }).click()
  await expect(page.getByRole('region', { name: 'Analysis' })).toContainText('quality grade : excellent')
  await page.getByRole('button', { name: 'Bit-level analysis' }).click()
  await expect(page.getByRole('region', { name: 'Analysis' })).toContainText('FIPS monobit test')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-sequencer.png') })

  await tool(page, 'Locator').click()
  const search = page.getByRole('form', { name: 'Search all traffic' })
  await search.getByRole('searchbox').fill('page /needle')
  await search.getByRole('button', { name: 'Search' }).click()
  await expect(page.getByLabel('Search result')).toHaveText('1 message')
  await page.locator('tbody tr:visible').click()
  await expect(page.getByRole('region', { name: 'Response' }).last()).toContainText('page /needle')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-locator.png') })

  // Not started: that would register with a public server.
  await tool(page, 'Collaborator').click()
  await expect(page.getByLabel('Collaborator state')).toContainText('Starting registers with https://')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-collaborator.png') })
})

test('a setting changes what the proxy does', async ({ page }) => {
  const { link, proxyPort } = await start()
  expect(await visit(proxyPort, '/before')).toContain('<script>')
  await page.goto(link)
  await page.getByRole('button', { name: 'Settings', exact: true }).click()
  await page.getByLabel('Find a setting').fill('all javascript')
  const box = page.getByLabel('Remove all JavaScript')
  await box.click()
  await expect(box).toBeChecked()
  expect(await visit(proxyPort, '/after')).not.toContain('<script>')
  await page.getByLabel('Find a setting').fill('')
  await page.getByLabel('SOCKS proxy port').fill('99999')
  await page.keyboard.press('Enter')
  await expect(page.getByRole('region', { name: 'Network' }).getByRole('alert')).toContainText('from 1 to 65535')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-settings.png') })
  await box.click()
  await expect(box).not.toBeChecked()
})

test('an agent is connected, asks, and is answered', async ({ page }) => {
  const { link } = await start()
  await page.goto(link)
  await page.getByRole('button', { name: 'Settings', exact: true }).click()
  await page.getByLabel('MCP server port').fill(String(await freePort()))
  await page.keyboard.press('Enter')
  await tool(page, 'Agents').click()
  await page.getByRole('button', { name: 'Connect MCP agent' }).click()
  const { mcpServers } = JSON.parse((await page.getByRole('region', { name: 'How to connect it' }).locator('pre').textContent())!)
  const { url, headers } = mcpServers['open-suite']
  const call = async (name: string, args: object) =>
    (
      await fetch(url, {
        method: 'POST',
        headers: { ...headers, 'Content-Type': 'application/json', Accept: 'application/json, text/event-stream' },
        body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name, arguments: args } }),
      })
    ).text()

  await tool(page, 'Decoder').click()
  const denied = call('set_proxy_intercept_state', { intercepting: true })
  const request = page.getByRole('alertdialog')
  await expect(request).toContainText('asks to use set_proxy_intercept_state')
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-asked.png') })
  await request.getByRole('button', { name: 'Deny' }).click()
  expect(await denied).toContain('denied')
  await expect(request).toBeHidden()
  const allowed = call('set_proxy_intercept_state', { intercepting: true })
  await request.getByRole('button', { name: 'Allow' }).click()
  expect(await allowed).not.toContain('denied')

  await tool(page, 'Agents').click()
  await expect(page.getByRole('row', { name: /set_proxy_intercept_state Denied/ })).toBeVisible()
  await expect(page.getByRole('row', { name: /set_proxy_intercept_state Done/ })).toBeVisible()
  if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-agents.png') })
  await page.getByRole('button', { name: 'Delete agent' }).click()
  await page.getByRole('button', { name: /^Delete Agent/ }).click()
  await expect(page.getByText('Let AI tools on this computer')).toBeVisible()
  await tool(page, 'Extensions').click()
  await expect(page.getByRole('region', { name: 'Extensions' })).toContainText('No extensions were added.')
})

test('a scan started from the page crawls with a browser and finds what is wrong', async ({ page }) => {
  test.skip(!canScan, 'needs ./fetch-zap.sh and ./fetch-browser.sh')
  test.setTimeout(480_000)
  page.setDefaultTimeout(15_000)
  const asked = new Set<string>()
  // The link is only there once a browser has run the script, and what it leads to repeats what it is given.
  const target = http.createServer((req, res) => {
    const { pathname, searchParams } = new URL(req.url!, 'http://target')
    asked.add(pathname)
    res.setHeader('Content-Type', 'text/html')
    if (pathname === '/') res.end(`<html><body><script>const a = document.createElement('a'); a.href = '/sea' + 'rch?q=hi'; a.textContent = 'Search'; document.body.append(a)</script></body></html>`)
    else if (pathname === '/search') res.end(`<html><body>You searched for ${searchParams.get('q')}</body></html>`)
    else res.writeHead(404).end('nothing here')
  })
  await new Promise<void>((ready) => target.listen(0, '127.0.0.1', ready))
  try {
    const { link } = await start()
    await page.goto(link)
    // Nothing outside this computer has a part in it.
    await page.getByRole('button', { name: 'Settings', exact: true }).click()
    await page.getByRole('region', { name: 'Collaborator' }).getByRole('combobox').selectOption({ label: "Don't use Collaborator" })
    await tool(page, 'Dashboard').click()
    await page.getByRole('button', { name: 'New scan' }).click()
    const dialog = page.getByRole('dialog', { name: 'New scan' })
    await dialog.getByLabel(/Addresses to scan/).fill(`http://127.0.0.1:${(target.address() as AddressInfo).port}/`)
    await dialog.getByLabel('Configuration').selectOption('Lightweight')
    await dialog.getByRole('button', { name: 'Start scan' }).click()
    await expect(dialog).toHaveCount(0)
    const card = page.getByRole('region', { name: 'Tasks' }).getByRole('listitem').filter({ hasText: 'Crawl and audit' })
    await expect(card).toContainText('Finished', { timeout: 420_000 })
    if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-scanned.png') })
    expect([...asked]).toContain('/search')
    const details = page.getByRole('region', { name: 'Task details' })
    await details.getByRole('button', { name: 'Audit items' }).click()
    await details.getByRole('row', { name: /\/search/ }).first().click()
    await expect(details.getByRole('region', { name: 'Request' })).toContainText('GET /search')
    if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-audit-items.png') })
    await details.getByRole('navigation').getByRole('button', { name: 'Issues', exact: true }).click()
    await details.getByRole('row', { name: /Cross Site Scripting \(Reflected\)/ }).first().click()
    await details.getByRole('navigation', { name: 'Of the chosen issue' }).getByRole('button', { name: 'Response' }).click()
    await expect(details.getByRole('region', { name: 'Response' })).toContainText('You searched for')
    if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '-issues.png') })
    await page.getByRole('button', { name: 'All issues' }).click()
    await expect(page.getByRole('region', { name: 'All issues' })).toContainText('Cross Site Scripting (Reflected)')
  } finally {
    target.closeAllConnections()
    target.close()
  }
})

test('what another program left in the browser at this address makes way', async ({ page }) => {
  // It answers every page itself, from what it kept, and changes the address as such programs do.
  const worker = `self.addEventListener('install', () => self.skipWaiting())
    self.addEventListener('activate', (e) => e.waitUntil(clients.claim()))
    self.addEventListener('fetch', (e) => e.request.mode === 'navigate' && e.respondWith(new Response('<h1>Error 404</h1>', { headers: { 'Content-Type': 'text/html' } })))`
  const before = http.createServer((req, res) => {
    const script = req.url === '/sw.js'
    res.setHeader('Content-Type', script ? 'text/javascript' : 'text/html')
    res.end(script ? worker : `<h1>Chat</h1><script>navigator.serviceWorker.register('/sw.js')</script>`)
  })
  await new Promise<void>((ready) => before.listen(0, '127.0.0.1', ready))
  const { port } = before.address() as AddressInfo
  await page.goto(`http://127.0.0.1:${port}/`)
  await page.evaluate(async () => {
    await navigator.serviceWorker.ready
    if (!navigator.serviceWorker.controller) await new Promise((taken) => navigator.serviceWorker.addEventListener('controllerchange', taken, { once: true }))
  })
  await page.goto(`http://127.0.0.1:${port}/`)
  await expect(page.getByRole('heading', { name: 'Error 404' })).toBeVisible()
  before.closeAllConnections()
  await new Promise((closed) => before.close(closed))

  const { link } = await start(port)
  await page.goto('about:blank')
  await page.goto(link)
  await expect(page.getByRole('navigation', { name: 'Tools' })).toBeVisible({ timeout: 15_000 })
  expect(await page.evaluate(async () => (await navigator.serviceWorker.getRegistrations()).length)).toBe(0)
  await page.reload()
  await expect(page.getByRole('navigation', { name: 'Tools' })).toBeVisible()
})
