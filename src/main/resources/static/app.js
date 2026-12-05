const byId = id => document.getElementById(id)
const labels = { DELIVERED: '已签收', SHIPPED: '运输中', SUBMITTED: '待受理', IN_PROGRESS: '处理中', RESOLVED: '已结案' }
let session
let selected
let draft
let orderTurn = 0
let resetContext = true
let chatRun
let threadId
let activeTicketId
let detailTurn = 0
const ticketDate = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })

async function api(path, method = 'GET', payload) {
  const response = await fetch(path, {
    method,
    headers: payload === undefined ? {} : {
      'Content-Type': 'application/json',
      [session.csrfHeader]: session.csrfToken,
    },
    body: payload === undefined ? undefined : JSON.stringify(payload),
  })
  if (response.redirected && new URL(response.url).pathname === '/login') {
    window.location.assign('/login')
    throw new Error('登录已失效，请重新登录。')
  }
  if (!response.ok) {
    const message = {
      400: '请核对商品、数量和情况说明。',
      403: '当前账号不能执行这个操作。请检查登录角色。',
      404: '没有找到该记录，或它不属于当前账号。',
      409: '当前订单、工单状态或草稿版本已变化，请重新核对。',
    }[response.status]
    throw new Error(message ?? '请求未成功，请重试。')
  }
  return response.json()
}

async function streamReply(turn, runThreadId, signal, onProgress) {
  const runId = crypto.randomUUID()
  const response = await fetch('/api/assistant/events', {
    method: 'POST',
    headers: {
      Accept: 'text/event-stream',
      'Content-Type': 'application/json',
      [session.csrfHeader]: session.csrfToken,
    },
    body: JSON.stringify({ threadId: runThreadId, runId, turn }),
    signal,
  })
  if (!response.ok || !response.headers.get('Content-Type')?.startsWith('text/event-stream')) {
    throw new Error('助手事件流不可用。')
  }
  let pending = ''
  let started = false
  let result
  for await (const chunk of response.body.pipeThrough(new TextDecoderStream())) {
    pending += chunk
    let end
    while ((end = /\r?\n\r?\n/.exec(pending))) {
      const frame = pending.slice(0, end.index)
      pending = pending.slice(end.index + end[0].length)
      const data = frame.split(/\r?\n/).filter(line => line.startsWith('data:'))
        .map(line => line.slice(5).replace(/^ /, '')).join('\n')
      if (!data) continue
      const event = JSON.parse(data)
      const matchesRun = event.runId === runId && event.threadId === runThreadId
      if (event.type === 'RUN_STARTED' && matchesRun) {
        started = true
        onProgress('正在核对。你仍可使用手动表单。')
      } else if (started && event.type === 'CUSTOM' && event.name === 'aftersales.order_checked') {
        onProgress('已核对本人订单，正在整理答复。')
      } else if (started && event.type === 'RUN_FINISHED' && matchesRun) {
        result = event.result
      } else if (event.type === 'RUN_ERROR') {
        throw new Error('助手事件流中断。')
      }
    }
  }
  if (result && !pending.trim()) return result
  throw new Error('助手未返回本轮结果。')
}

function text(id, value) {
  byId(id).textContent = value
}

function element(tag, className, value) {
  const node = document.createElement(tag)
  node.className = className
  node.textContent = value
  return node
}

function setStatus(id, value, tone) {
  const node = byId(id)
  node.dataset.tone = tone
  node.textContent = value
}

function guard(callback) {
  return async event => {
    event?.preventDefault()
    try {
      text('notice', '')
      await callback(event)
    } catch (error) {
      setStatus('notice', error.message, 'error')
    }
  }
}

function options(target, entries) {
  byId(target).replaceChildren(...entries.map(({ id, label }) => new Option(label, id)))
}

function list(id, entries, render, emptyMessage = '暂无记录') {
  const items = entries.map(entry => {
    const item = document.createElement('li')
    item.append(render(entry))
    return item
  })
  if (!items.length) {
    items.push(element('li', 'empty-row', emptyMessage))
  }
  byId(id).replaceChildren(...items)
}

function itemLimit(itemSelect, quantityField) {
  const itemId = Number(byId(itemSelect).value)
  const item = selected?.items.find(candidate => candidate.id === itemId)
  byId(quantityField).max = item?.purchasedQuantity ?? 1
  if (quantityField === 'quantity') {
    text('quantity-hint', item ? '此商品购买了 ' + item.purchasedQuantity + ' 件。' : '请先选择商品。')
  }
}

function clearDraft() {
  draft = undefined
  byId('draft').hidden = true
  byId('confirm').disabled = true
}

async function loadOrder() {
  const turn = ++orderTurn
  chatRun?.abort()
  chatRun = undefined
  threadId = crypto.randomUUID()
  selected = undefined
  resetContext = true
  byId('manual-submit').disabled = true
  byId('chat-submit').disabled = true
  byId('chat-example').disabled = true
  byId('message').disabled = true
  byId('message').value = ''
  text('ai-status', '')
  byId('citations').replaceChildren()
  clearDraft()
  const orderId = byId('order').value
  byId('order-state').removeAttribute('data-status')
  text('order-state', orderId ? '读取中' : '没有订单')
  text('manual-hint', orderId ? '正在读取订单信息。' : '暂无可申报的订单。')
  byId('order-items').replaceChildren()
  options('item', [])
  text('quantity-hint', '请先选择商品。')
  if (!orderId) return
  const order = await api('/api/orders/' + orderId)
  if (turn !== orderTurn) return
  selected = order
  byId('chat-submit').disabled = false
  byId('chat-example').disabled = selected.items.length === 0
  byId('message').disabled = false
  text('order-state', labels[selected.status] ?? selected.status)
  byId('order-state').dataset.status = selected.status
  list('order-items', selected.items, item => {
    const contents = document.createDocumentFragment()
    contents.append(element('strong', 'order-item-name', item.productName),
      element('span', 'order-item-meta', '明细 ' + item.id + ' / 已购 ' + item.purchasedQuantity + ' 件'))
    return contents
  }, '此订单没有商品明细。')
  const entries = selected.items.map(item => ({ id: item.id, label: item.id + ' · ' + item.productName }))
  options('item', entries)
  options('draft-item', entries)
  itemLimit('item', 'quantity')
  byId('quantity').value = 1
  byId('description').value = ''
  byId('manual-submit').disabled = selected.status !== 'DELIVERED' || !entries.length
  text('manual-hint', selected.status === 'DELIVERED' ? '提交后可在下方查看进度。' : '订单签收后才能申报。')
}

function submission(prefix = '') {
  return {
    orderId: selected.id,
    itemId: Number(byId(prefix + 'item').value),
    missingQuantity: Number(byId(prefix + 'quantity').value),
    description: byId(prefix + 'description').value.trim(),
  }
}

async function showReceipt(receipt) {
  setStatus('notice', '工单已提交：' + receipt.ticketId, 'success')
  await loadTickets(false)
  await loadDetail(false, receipt.ticketId)
}

async function loadTickets(support) {
  const path = support ? '/api/support/tickets' : '/api/tickets'
  const rows = await api(path)
  list(support ? 'support-tickets' : 'customer-tickets', rows, row => {
    const button = document.createElement('button')
    button.type = 'button'
    button.className = 'quiet ticket-link'
    button.dataset.ticketId = row.id
    if (row.id === activeTicketId) button.setAttribute('aria-current', 'true')
    const badge = element('span', 'badge', labels[row.status] ?? row.status)
    badge.dataset.status = row.status
    button.append(element('span', 'ticket-id', '#' + row.orderId + ' / ' + row.id.slice(0, 8)), badge)
    button.addEventListener('click', guard(() => loadDetail(support, row.id)))
    return button
  }, support ? '当前没有待处理工单。' : '还没有工单。提交后可在这里查看。')
}

async function loadDetail(support, id) {
  const turn = ++detailTurn
  const base = support ? '/api/support/tickets/' : '/api/tickets/'
  const { ticket, history } = await api(base + id)
  if (turn !== detailTurn) return
  activeTicketId = id
  const rows = byId(support ? 'support-tickets' : 'customer-tickets').querySelectorAll('[data-ticket-id]')
  for (const row of rows) {
    if (row.dataset.ticketId === id) row.setAttribute('aria-current', 'true')
    else row.removeAttribute('aria-current')
  }
  const target = byId(support ? 'support-detail' : 'customer-detail')
  const heading = element('h3', 'ticket-id', '工单 ' + id)
  const summary = element('p', 'ticket-summary',
    '订单 #' + ticket.orderId + ' / 明细 ' + ticket.itemId + ' / 少 ' + ticket.missingQuantity + ' 件：' + ticket.description)
  const timeline = document.createElement('ol')
  timeline.className = 'ruled timeline'
  timeline.setAttribute('aria-label', '处理进度')
  for (const event of history) {
    const entry = document.createElement('li')
    const timestamp = element('time', '', ticketDate.format(new Date(event.createdAt)))
    timestamp.dateTime = event.createdAt
    entry.append(element('strong', '', labels[event.status] ?? event.status), timestamp)
    timeline.append(entry)
  }
  target.replaceChildren(heading, summary, timeline)
  const next = { SUBMITTED: 'IN_PROGRESS', IN_PROGRESS: 'RESOLVED' }[ticket.status]
  if (support && next) {
    const button = document.createElement('button')
    button.textContent = next === 'IN_PROGRESS' ? '开始处理' : '标记结案'
    button.addEventListener('click', guard(async () => {
      await busy(button, async () => {
        await api(base + id + '/status', 'PATCH', { status: next })
        await loadTickets(true)
        await loadDetail(true, id)
      })
    }))
    target.append(button)
  }
}

async function busy(button, action) {
  button.disabled = true
  try { return await action() } finally { button.disabled = false }
}

byId('order').addEventListener('change', guard(loadOrder))
byId('item').addEventListener('change', () => itemLimit('item', 'quantity'))
byId('refresh-support').addEventListener('click', guard(() => loadTickets(true)))
byId('refresh-customer').addEventListener('click', guard(async event => {
  const id = activeTicketId
  await busy(event.currentTarget, async () => {
    await loadTickets(false)
    if (id && id === activeTicketId) await loadDetail(false, id)
  })
}))
byId('chat-example').addEventListener('click', () => {
  const item = selected?.items[0]
  if (!item) return
  byId('message').value = '我想申报少件，明细' + item.id + '，少了1件，情况：收到的商品比订单少一件'
  byId('message').focus()
})
byId('logout').addEventListener('click', guard(async () => {
  await fetch('/logout', { method: 'POST', headers: { [session.csrfHeader]: session.csrfToken } })
  window.location.assign('/login')
}))
byId('manual').addEventListener('submit', guard(async event => {
  if (selected?.status !== 'DELIVERED') return
  try {
    await busy(event.submitter, async () => showReceipt(await api('/api/tickets', 'POST', submission())))
  } finally {
    event.submitter.disabled = selected?.status !== 'DELIVERED'
  }
}))

byId('chat').addEventListener('submit', guard(async event => {
  if (!selected || chatRun) return
  const turn = orderTurn
  const run = new AbortController()
  chatRun = run
  byId('chat-submit').disabled = true
  byId('citations').replaceChildren()
  setStatus('ai-status', '正在连接助手。你仍可使用手动表单。', 'loading')
  let reply
  try {
    reply = await streamReply({ orderId: selected.id, message: byId('message').value, resetContext }, threadId,
      run.signal, progress => {
        if (turn === orderTurn) setStatus('ai-status', progress, 'loading')
      })
  } catch {
    if (turn === orderTurn) setStatus('ai-status', '助手请求未成功。可重试，或使用手动表单。', 'warning')
    return
  } finally {
    if (chatRun === run) {
      chatRun = undefined
      byId('chat-submit').disabled = !selected
    }
  }
  if (turn !== orderTurn) return
  resetContext = false
  setStatus('ai-status', reply.message, ['ASK', 'ANSWER', 'DRAFT'].includes(reply.kind) ? 'success' : 'warning')
  if (reply.citations.length) {
    list('citations', reply.citations, citation => {
      const reference = document.createDocumentFragment()
      reference.append(element('strong', 'citation-title', citation.id + ' v' + citation.version + ' / ' + citation.title),
        document.createTextNode(citation.text))
      return reference
    })
  } else {
    byId('citations').replaceChildren()
  }
  if (reply.suggestion) {
    clearDraft()
    byId('draft').hidden = false
    text('draft-state', 'AI 建议，尚未保存或建单。')
    byId('draft-item').value = reply.suggestion.itemId
    byId('draft-quantity').value = reply.suggestion.missingQuantity
    byId('draft-description').value = reply.suggestion.description
    itemLimit('draft-item', 'draft-quantity')
  }
}))

byId('draft-form').addEventListener('input', () => {
  itemLimit('draft-item', 'draft-quantity')
  byId('confirm').disabled = true
  if (draft) text('draft-state', '有未保存的修改。')
})

byId('draft-form').addEventListener('submit', guard(event => busy(event.submitter, async () => {
  const turn = orderTurn
  const payload = submission('draft-')
  const saved = draft
    ? await api('/api/tickets/drafts/' + draft.id, 'PUT', { version: draft.version, submission: payload })
    : await api('/api/tickets/drafts', 'POST', payload)
  if (turn !== orderTurn) return
  draft = saved
  const current = submission('draft-')
  const unchanged = Object.keys(payload).every(key => payload[key] === current[key])
  byId('confirm').disabled = !unchanged
  text('draft-state', unchanged ? '第 ' + draft.version + ' 版已保存，尚未建单。' : '有未保存的修改。')
})))

byId('confirm').addEventListener('click', guard(async event => {
  if (!draft || event.currentTarget.disabled) return
  const button = event.currentTarget
  const confirming = draft
  button.disabled = true
  try {
    const receipt = await api('/api/tickets/drafts/' + confirming.id + '/confirm', 'POST', { version: confirming.version })
    if (draft === confirming) clearDraft()
    await showReceipt(receipt)
  } catch (error) {
    if (draft === confirming) button.disabled = false
    throw error
  }
}))

await guard(async () => {
  session = await api('/api/session')
  text('account', session.username)
  byId('logout').hidden = false
  const support = session.authorities.includes('ROLE_SUPPORT')
  byId(support ? 'support' : 'customer').hidden = false
  if (!support) {
    const orders = await api('/api/orders')
    options('order', orders.map(order => ({ id: order.id, label: '#' + order.id + ' · ' + (labels[order.status] ?? order.status) })))
    await loadOrder()
  }
  await loadTickets(support)
})()
