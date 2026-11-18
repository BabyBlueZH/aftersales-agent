const byId = id => document.getElementById(id)
const labels = { DELIVERED: '已签收', SHIPPED: '运输中', SUBMITTED: '待受理', IN_PROGRESS: '处理中', RESOLVED: '已结案' }
let session
let selected
let draft
let orderTurn = 0
let resetContext = true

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

function text(id, value) {
  byId(id).textContent = value
}

function guard(callback) {
  return async event => {
    event?.preventDefault()
    try {
      text('notice', '')
      await callback(event)
    } catch (error) {
      text('notice', error.message)
    }
  }
}

function options(target, entries) {
  byId(target).replaceChildren(...entries.map(({ id, label }) => new Option(label, id)))
}

function list(id, entries, render) {
  const items = entries.map(entry => {
    const item = document.createElement('li')
    item.append(render(entry))
    return item
  })
  if (!items.length) {
    const empty = document.createElement('li')
    empty.textContent = '暂无记录'
    items.push(empty)
  }
  byId(id).replaceChildren(...items)
}

function itemLimit(itemSelect, quantityField) {
  const itemId = Number(byId(itemSelect).value)
  const item = selected?.items.find(candidate => candidate.id === itemId)
  byId(quantityField).max = item?.purchasedQuantity ?? 1
}

function clearDraft() {
  draft = undefined
  byId('draft').hidden = true
  byId('confirm').disabled = true
}

async function loadOrder() {
  const turn = ++orderTurn
  selected = undefined
  resetContext = true
  byId('manual-submit').disabled = true
  byId('chat-submit').disabled = true
  byId('message').disabled = true
  byId('message').value = ''
  text('ai-status', '')
  byId('citations').replaceChildren()
  clearDraft()
  const orderId = byId('order').value
  if (!orderId) return
  const order = await api('/api/orders/' + orderId)
  if (turn !== orderTurn) return
  selected = order
  byId('chat-submit').disabled = false
  byId('message').disabled = false
  text('order-state', labels[selected.status] ?? selected.status)
  list('order-items', selected.items, item => item.id + ' · ' + item.productName + ' × ' + item.purchasedQuantity)
  const entries = selected.items.map(item => ({ id: item.id, label: item.id + ' · ' + item.productName }))
  options('item', entries)
  options('draft-item', entries)
  itemLimit('item', 'quantity')
  byId('quantity').value = 1
  byId('description').value = ''
  byId('manual-submit').disabled = selected.status !== 'DELIVERED' || !entries.length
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
  text('notice', '工单已提交：' + receipt.ticketId)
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
    button.textContent = '#' + row.orderId + ' · ' + (labels[row.status] ?? row.status) + ' · ' + row.id.slice(0, 8)
    button.addEventListener('click', guard(() => loadDetail(support, row.id)))
    return button
  })
}

async function loadDetail(support, id) {
  const base = support ? '/api/support/tickets/' : '/api/tickets/'
  const { ticket, history } = await api(base + id)
  const target = byId(support ? 'support-detail' : 'customer-detail')
  const heading = document.createElement('h3')
  heading.textContent = '工单 ' + id
  const summary = document.createElement('p')
  summary.textContent = '#' + ticket.orderId + ' / 明细 ' + ticket.itemId + ' / 少 ' + ticket.missingQuantity + ' 件：' + ticket.description
  const timeline = document.createElement('ol')
  timeline.className = 'ruled'
  for (const event of history) {
    const entry = document.createElement('li')
    entry.textContent = (labels[event.status] ?? event.status) + ' · ' + new Date(event.createdAt).toLocaleString('zh-CN')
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

byId('chat').addEventListener('submit', guard(event => busy(event.submitter, async () => {
  if (!selected) return
  const turn = orderTurn
  text('ai-status', '正在核对。你仍可使用手动表单。')
  const reply = await api('/api/assistant/chat', 'POST', { orderId: selected.id, message: byId('message').value, resetContext })
  if (turn !== orderTurn) return
  resetContext = false
  text('ai-status', reply.message)
  if (reply.citations.length) {
    list('citations', reply.citations, citation => citation.id + ' v' + citation.version + ' · ' + citation.title + '：' + citation.text)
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
}).finally(() => {
  event.submitter.disabled = !selected
})))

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
