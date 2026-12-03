import assert from 'node:assert/strict'
import { createHash, randomBytes } from 'node:crypto'
import { mkdir } from 'node:fs/promises'
import { createServer } from 'node:http'
import path from 'node:path'
import { chromium, expect } from '@playwright/test'

const provider = 'volcengine-supabase'
const app = new URL(process.env.FIXTURE_APP_ORIGIN ?? 'http://127.0.0.1:58181').origin
assert.equal(new URL(app).hostname, '127.0.0.1', 'Use a disposable local deployment')
const project = 'http://127.0.0.1:58182'
const callback = app + '/login/oauth2/code/' + provider
const historical = app + '/space/global/oauth-fixture?version=1.0.0'
const evidence = process.env.FIXTURE_EVIDENCE_DIR
const disabled = process.argv.includes('--disabled')
const clientId = process.env.OAUTH2_VOLCENGINE_SUPABASE_CLIENT_ID
const secret = process.env.OAUTH2_VOLCENGINE_SUPABASE_CLIENT_SECRET
const apikey = process.env.OAUTH2_VOLCENGINE_SUPABASE_API_KEY
const codes = new Map()
const tokens = new Map()
const counts = { authorize: 0, token: 0, userinfo: 0 }
let subject = 'fixture-account-one'

async function screenshot(page, name) {
  if (!evidence) return
  await mkdir(evidence, { recursive: true })
  await page.screenshot({ path: path.join(evidence, name + '.png') })
}

function replyJson(res, body) {
  res.writeHead(200, { 'content-type': 'application/json', 'cache-control': 'no-store' })
  res.end(JSON.stringify(body))
}

// Only the upstream OAuth server is simulated. Do not print requests, tokens or cookies.
async function respond(req, res) {
  const url = new URL(req.url, project)
  if (req.method === 'GET' && url.pathname === '/auth/v1/oauth/authorize') {
    const q = url.searchParams
    assert.equal(q.get('response_type'), 'code')
    assert.equal(q.get('client_id'), clientId)
    assert.equal(q.get('redirect_uri'), callback)
    assert.deepEqual(q.get('scope').split(' ').sort(), ['email', 'profile'])
    assert.ok(q.get('state'))
    assert.equal(q.get('code_challenge_method'), 'S256')
    assert.match(q.get('code_challenge'), /^[A-Za-z0-9_-]{43}$/)
    const code = randomBytes(24).toString('hex')
    codes.set(code, { challenge: q.get('code_challenge'), subject })
    const destination = new URL(callback)
    destination.searchParams.set('state', q.get('state'))
    destination.searchParams.set('code', code)
    counts.authorize++
    res.writeHead(302, { location: destination.href, 'cache-control': 'no-store' })
    res.end()
    return
  }
  if (req.method === 'POST' && url.pathname === '/auth/v1/oauth/token') {
    assert.ok(req.headers.authorization === 'Basic ' + Buffer.from(clientId + ':' + secret).toString('base64'), 'client authentication')
    const chunks = []
    for await (const chunk of req) chunks.push(chunk)
    const form = new URLSearchParams(Buffer.concat(chunks).toString())
    assert.equal(form.get('grant_type'), 'authorization_code')
    assert.equal(form.get('redirect_uri'), callback)
    const item = codes.get(form.get('code'))
    assert.ok(item, 'fresh code')
    codes.delete(form.get('code'))
    const verifier = form.get('code_verifier') ?? ''
    assert.ok(/^[A-Za-z0-9._~-]{43,128}$/.test(verifier), 'valid verifier')
    assert.ok(createHash('sha256').update(verifier).digest('base64url') === item.challenge, 'S256 verifier')
    const token = randomBytes(32).toString('hex')
    tokens.set(token, item.subject)
    counts.token++
    replyJson(res, { access_token: token, token_type: 'Bearer', expires_in: 300 })
    return
  }
  if (req.method === 'GET' && url.pathname === '/auth/v1/oauth/userinfo') {
    assert.ok(req.headers.apikey === apikey, 'project API key')
    const match = /^Bearer (.+)$/.exec(req.headers.authorization ?? '')
    assert.ok(match && tokens.has(match[1]), 'issued access token')
    counts.userinfo++
    replyJson(res, { sub: tokens.get(match[1]), name: 'OAuth Fixture', email: 'oauth-fixture@example.test', email_verified: true })
    return
  }
  res.writeHead(404).end()
}

async function newPage(browser) {
  const context = await browser.newContext({ viewport: { width: 1280, height: 820 } })
  await context.addInitScript(() => localStorage.setItem('i18nextLng', 'en'))
  return context.newPage()
}

async function enterLogin(page) {
  await page.goto(historical)
  await expect(page.getByText('Viewing historical v1.0.0')).toBeVisible()
  await page.getByRole('link', { name: 'Login', exact: true }).click()
  await expect(page).toHaveURL(url => url.pathname === '/login' && url.searchParams.get('returnTo') === new URL(historical).pathname + '?version=1.0.0')
}

async function login(browser, capture) {
  const page = await newPage(browser)
  try {
    await enterLogin(page)
    assert.equal((await page.request.get(app + '/api/v1/auth/me')).status(), 401)
    const button = page.getByRole('button', { name: /volcengine-supabase/i })
    await expect(button).toBeVisible()
    if (capture) await screenshot(page, 'login')
    await button.click()
    await expect(page).toHaveURL(historical)
    await expect(page.getByText('Viewing historical v1.0.0')).toBeVisible()
    const me = await page.request.get(app + '/api/v1/auth/me')
    assert.equal(me.status(), 200)
    const { data } = await me.json()
    assert.equal(data.oauthProvider, provider)
    assert.equal(data.email, 'oauth-fixture@example.test')
    assert.ok(data.userId)
    const restricted = await page.request.get(app + '/api/v1/skills/oauth-fixture-team/oauth-fixture-private')
    assert.equal(restricted.status(), 403)
    if (capture) await screenshot(page, 'historical-version')
    return data.userId
  } finally {
    await page.context().close()
  }
}

const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH })
let server
try {
  if (disabled) {
    const page = await newPage(browser)
    await enterLogin(page)
    const methods = (await (await page.request.get(app + '/api/v1/auth/methods')).json()).data
    assert.ok(methods.some(method => method.provider === 'local'))
    assert.ok(!methods.some(method => method.provider === provider))
    await expect(page.getByLabel('Password', { exact: true })).toBeVisible()
    await screenshot(page, 'disabled-login')
    const username = 'fixture_' + randomBytes(5).toString('hex')
    const password = randomBytes(16).toString('hex') + '!Aa2'
    await page.getByRole('link', { name: 'Sign up now' }).click()
    await page.getByLabel('Username').fill(username)
    await page.getByLabel('Email').fill(username + '@example.test')
    await page.getByLabel('Password', { exact: true }).fill(password)
    await page.getByRole('button', { name: 'Register & Login' }).click()
    await expect(page).toHaveURL(historical)
    const credentialsPage = await newPage(browser)
    await enterLogin(credentialsPage)
    await credentialsPage.getByLabel('Username').fill(username)
    await credentialsPage.getByLabel('Password', { exact: true }).fill(password)
    await credentialsPage.getByRole('button', { name: 'Login', exact: true }).click()
    await expect(credentialsPage).toHaveURL(historical)
    assert.equal((await credentialsPage.request.get(app + '/api/v1/auth/me')).status(), 200)
    console.log('PASS disabled profile: provider absent, existing password registration and login establish sessions')
  } else {
    assert.ok(clientId && secret && apikey, 'Supply isolated fixture client and API key')
    server = createServer((req, res) => respond(req, res).catch(error => {
      console.error('Fixture rejected request:', error.message)
      res.writeHead(400).end()
    }))
    await new Promise((resolve, reject) => server.once('error', reject).listen(58182, '127.0.0.1', resolve))
    const first = await login(browser, true)
    assert.equal(await login(browser, false), first)
    subject = 'fixture-account-two'
    assert.notEqual(await login(browser, false), first)
    assert.deepEqual(counts, { authorize: 3, token: 3, userinfo: 3 })
    console.log('PASS three fresh browser sessions: S256 + client authentication, UserInfo with both headers, historical version return, space-only skill denied, stable identity, same-email subjects distinct')
  }
} finally {
  await browser.close()
  server?.close()
}
