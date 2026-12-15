import { setTimeout as wait } from 'node:timers/promises'
import JSONbig from 'json-bigint'

const parse = JSONbig({ storeAsString: true }).parse
const base = 'http://127.0.0.1:10011/api'
async function call(user, path, data, method = 'POST') {
  const response = await fetch(base + path, {
    method, headers: { 'Content-Type': 'application/json', ...(user ? { 'Access-Token': user.accessToken } : {}) },
    body: data == null ? undefined : JSON.stringify(data), signal: AbortSignal.timeout(15000)
  })
  const res = parse(await response.text())
  if (Array.isArray(res)) return res
  if (res.code !== 200) throw new Error(path + ' ' + res.code + ' ' + res.message)
  return res.data
}
const login = (n) => call(null, '/user/login/password', {
  email: 'demo' + n + '@pulsetalk.local', password: process.env.PULSE_DEMO_PASSWORD || 'Demo123456'
})
async function eventually(test, label, timeout = 12000) {
  const start = Date.now()
  while (Date.now() - start < timeout) {
    const result = await test()
    if (result) return result
    await wait(100)
  }
  throw new Error('Timed out: ' + label)
}

const sockets = []
async function connect(user) {
  const ws = new WebSocket('ws://127.0.0.1:19101/ws/netty', ['pulsetalk', 'auth.' + user.accessToken])
  sockets.push(ws)
  const frames = []
  const send = (frame) => ws.send(JSON.stringify(frame))
  ws.onmessage = ({data}) => { if (data !== 'pong') frames.push(parse(data)) }
  ws.onopen = () => send({event: 'client.hello',version: 2})
  await eventually(() => frames.some((f) => f.event === 'server.hello'), 'handshake')
  return { ws, frames, send }
}


export { call, login, eventually, connect, sockets }
