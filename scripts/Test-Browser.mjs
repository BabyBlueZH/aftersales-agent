import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'

const [base, browserPath, profile] = process.argv.slice(2)
const mode = process.env.AFTERSALES_ASSISTANT_MODE
const browserEnv = Object.fromEntries(
  ['PATH', 'SystemRoot', 'TEMP', 'TMP', 'USERPROFILE', 'LOCALAPPDATA', 'ProgramFiles']
    .filter(name => process.env[name]).map(name => [name, process.env[name]]),
)
const browser = spawn(browserPath, [
  '--headless=new', '--disable-background-networking', '--no-first-run', '--no-default-browser-check',
  '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank',
], { env: browserEnv, stdio: 'ignore', windowsHide: true })
const browserExited = new Promise(resolve => {
  browser.once('exit', resolve)
  browser.once('error', resolve)
})
let socket
let commandId = 0
const responses = new Map()
const assistantNetwork = {}
let confirmation

async function until(check, label, timeout = 20000) {
  const deadline = Date.now() + timeout
  do {
    const result = await check()
    if (result) return result
    await delay(75)
  } while (Date.now() < deadline)
  throw new Error(`等待超时：${label}`)
}

function command(method, params = {}) {
  const id = ++commandId
  const { promise, resolve } = Promise.withResolvers()
  responses.set(id, resolve)
  socket.send(JSON.stringify({ id, method, params }))
  return Promise.race([promise, delay(20000, undefined, { ref: false })]).then(message => {
    responses.delete(id)
    if (!message || message.error) throw new Error(`Chromium CDP 失败：${method}`)
    return message.result
  })
}

async function page(expression) {
  const result = await command('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true })
  if (result.exceptionDetails) throw new Error('浏览器页面脚本失败。')
  return result.result.value
}

try {
  const port = await until(async () => {
    try { return (await readFile(join(profile, 'DevToolsActivePort'), 'utf8')).split(/\r?\n/)[0] }
    catch { return null }
  }, 'Chromium 调试端口', 8000)
  const targets = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json()
  socket = new WebSocket(targets.find(target => target.type === 'page').webSocketDebuggerUrl)
  await until(() => socket.readyState === WebSocket.OPEN, 'CDP 连接', 5000)
  socket.addEventListener('message', ({ data }) => {
    const msg = JSON.parse(data)
    if (msg.id) responses.get(msg.id)?.(msg)
    if (msg.method === 'Network.requestWillBeSent') {
      const { requestId, request } = msg.params
      const path = new URL(request.url).pathname
      if (request.method === 'POST' && path === '/api/assistant/events') assistantNetwork.requestId = requestId
      if (request.method === 'POST' && /^\/api\/tickets\/drafts\/[^/]+\/confirm$/.test(path)) {
        confirmation ??= { path, body: request.postData }
      }
    }
    if (msg.method === 'Network.loadingFinished' && msg.params.requestId === assistantNetwork.requestId) {
      assistantNetwork.finished = true
    }
  })
  await command('Page.enable')
  await command('Network.enable')
  await command('Page.navigate', { url: base + '/login' })
  await until(() => page("!!document.querySelector('[name=_csrf]')"), '登录页')
  await page(`document.querySelector('[name=username]').value = 'customer-a';
    document.querySelector('[name=password]').value = ${JSON.stringify(process.env.AFTERSALES_DEMO_PASSWORD)};
    document.querySelector('button[type=submit]').click(); true`)
  await until(() => page("document.querySelector('#account')?.textContent === 'customer-a' && document.querySelector('#order').options.length > 0"), '客户工作台')
  const orders = await page("Array.from(document.querySelector('#order').options, option => option.value)")
  assert.deepEqual(orders.sort(), ['1001', '1003'])
  await page(`globalThis.ticketRows = () => fetch('/api/tickets').then(response => response.json());
    globalThis.workbenchProgress = [];
    new MutationObserver(records => {
      for (const record of records) for (const node of record.addedNodes) workbenchProgress.push(node.textContent)
    }).observe(document.querySelector('#ai-status'), {childList:true});
    const order = document.querySelector('#order');
    order.value = '1001'; order.dispatchEvent(new Event('change')); true`)
  await until(() => page("!document.querySelector('#chat-submit').disabled"), '本人 1001 订单')
  assert.equal(await page('ticketRows().then(rows => rows.length)'), 0)
  await page("document.querySelector('#chat-example').click(); document.querySelector('#chat-submit').click(); true")
  await until(() => assistantNetwork.finished, '助手 SSE 结束')
  const responseBody = await command('Network.getResponseBody', { requestId: assistantNetwork.requestId })
  const serialized = responseBody.base64Encoded ? Buffer.from(responseBody.body, 'base64').toString() : responseBody.body
  const frames = serialized
    .split('\n\n').filter(frame => frame.startsWith('data: ')).map(frame => JSON.parse(frame.slice(6)))
  const events = frames.map(frame => frame.name ?? frame.type)
  const result = frames.at(-1)?.result
  const safeKind = typeof result?.kind === 'string' && /^[A-Z_]{1,40}$/.test(result.kind) ? result.kind : 'NO_RESULT'
  console.log(JSON.stringify({ mode, events, result: safeKind }))
  assert.equal(safeKind, 'DRAFT', '模型没有返回合法草稿')
  assert.deepEqual(events, ['RUN_STARTED', 'aftersales.order_checked', 'RUN_FINISHED'])
  assert.equal(result.suggestion.orderId, 1001)
  assert.equal(result.suggestion.itemId, 101)
  assert.equal(result.suggestion.missingQuantity, 1)
  await until(() => page("!document.querySelector('#draft').hidden"), '显示建议草稿')
  assert.equal(await page("workbenchProgress.some(text => text.includes('已核对本人订单'))"), true)
  assert.equal(await page('ticketRows().then(rows => rows.length)'), 0)
  await page("document.querySelector('#draft-save').click(); true")
  await until(() => page("!document.querySelector('#confirm').disabled"), '已保存草稿')
  assert.equal(await page('ticketRows().then(rows => rows.length)'), 0)
  await page("document.querySelector('#confirm').click(); true")
  await until(() => page("document.querySelector('#notice').dataset.tone === 'success'"), '点击确认后的工单回执')
  assert.ok(confirmation?.body, '未捕获实际确认请求')
  const version = JSON.parse(confirmation.body).version
  assert.equal(version, 1)
  const replay = await page(`(async () => {
    const before = await ticketRows();
    const session = await fetch('/api/session').then(response => response.json());
    const response = await fetch(${JSON.stringify(confirmation.path)}, {
      method: 'POST', headers: { 'Content-Type': 'application/json', [session.csrfHeader]: session.csrfToken },
      body: ${JSON.stringify(confirmation.body)}
    });
    const receipt = await response.json();
    const after = await ticketRows();
    return { status: response.status, afterClick: before.length, afterReplay: after.length,
      sameTicket: before[0]?.id === receipt.ticketId && after[0]?.id === receipt.ticketId,
      sameAsUi: document.querySelector('#notice').textContent.endsWith(receipt.ticketId) };
  })()`)
  assert.deepEqual(replay, { status: 200, afterClick: 1, afterReplay: 1, sameTicket: true, sameAsUi: true })
  console.log(JSON.stringify({ mode, orderId: 1001, itemId: 101, quantity: 1, progressVisible: true,
    ticketsBeforeSuggestion: 0, ticketsAfterSuggestion: 0, ticketsAfterSave: 0, version, ...replay }))
} catch (error) {
  console.error(error.message)
  process.exitCode = 1
} finally {
  if (socket?.readyState === WebSocket.OPEN) {
    socket.send(JSON.stringify({ id: ++commandId, method: 'Browser.close' }))
    socket.close()
  }
  await Promise.race([browserExited, delay(2500)])
  if (browser.exitCode === null && browser.signalCode === null) browser.kill()
}
