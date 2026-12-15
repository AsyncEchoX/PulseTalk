// Opt-in local load test. Never reads chat content or credentials from a normal user account.
import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { setTimeout as wait } from 'node:timers/promises'
import JSONbig from 'json-bigint'

const db = 'pulsetalk_v2_check'
const parse = JSONbig({ storeAsString: true }).parse
const run = Date.now().toString(36)
const mode = process.argv[2]
assert.ok(['--smoke', '--full'].includes(mode), 'Use --smoke or --full in the dedicated environment')
const seconds = mode === '--full' ? 600 : 15

function sql(statement) {
  const result = spawnSync('docker', ['exec', '-i', 'pulsetalk-mysql', 'sh', '-c',
    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 -uroot -D pulsetalk_v2_check -N'],
    { input:statement, encoding:'utf8', windowsHide:true, timeout:30000 })
  assert.equal(result.status, 0, 'Check the dedicated test database and Docker container')
  return result.stdout.trim()
}

async function request(port, path, data, token) {
  const res = await fetch('http://127.0.0.1:' + port + '/api/' + path, {
    method:'POST', signal:AbortSignal.timeout(15000),
    headers:{'Content-Type':'application/json', ...(token ? {'Access-Token':token} : {})},
    body:JSON.stringify(data)
  })
  const response = parse(await res.text())
  assert.equal(response.code, 200, path)
  return response.data
}

async function register(n) {
  const password = crypto.randomUUID().slice(0,18)
  const user = await request(28104, 'user/register', {
    email:'test' + n + '-' + run + '@example.invalid', nickname:'QA-' + n,
    password, confirmPassword:password
  })
  assert.match(String(user.userId), /^\d+$/)
  assert.ok(user.accessToken)
  return user
}

const connections = []
const pending = new Map()
const acks = [], searches = []
let received = 0, closed = 0, rejected = 0, failedSearches = 0

function connect(user) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket('ws://127.0.0.1:29101/ws/netty', ['pulsetalk', 'auth.' + user.accessToken])
    const timer = setTimeout(() => reject(Error('WebSocket handshake timed out')), 15000)
    connections.push(ws)
    ws.onopen = () => ws.send(JSON.stringify({event:'client.hello',version:2}))
    ws.onclose = () => { closed++ }
    ws.onmessage = ({data}) => {
      if (data === 'pong') return
      const event = parse(data)
      if (event.event === 'server.hello') { clearTimeout(timer); resolve() }
      if (event.event === 'msg.ack' && pending.has(event.clientMessageId)) {
        acks.push(performance.now() - pending.get(event.clientMessageId))
        pending.delete(event.clientMessageId)
      }
      if (event.event === 'msg.rejected') rejected++
      if (event.event === 'msg.created') received++
    }
  })
}

function summary(values) {
  const sorted = values.slice().sort((a,b) => a-b)
  const percentile = (p) => Math.round(sorted[Math.ceil(sorted.length*p)-1])
  return {n:values.length, p50:percentile(.5), p95:percentile(.95), p99:percentile(.99), max:percentile(1)}
}

async function runLoad() {
  assert.equal(sql('SELECT DATABASE()'), db)
  assert.equal(sql("SELECT COUNT(*) FROM user WHERE email NOT LIKE '%@example.invalid'"), '0')
  assert.equal(sql('SELECT COUNT(*) FROM message_search WHERE session_id=100'), '100000')
  const users = [await register(0)]
  assert.equal(sql('SELECT COUNT(*) FROM user WHERE user_id=' + users[0].userId), '1',
    'The user service must use the isolated database')
  while (users.length < 100) {
    const count = Math.min(5, 100-users.length)
    users.push(...await Promise.all(Array.from({length:count}, (_,i) => register(users.length+i))))
  }
  const first = Number(sql('SELECT MAX(session_id)+1 FROM `session` WHERE session_id BETWEEN 100 AND 10000'))
  assert.ok(first > 100 && first < 9991)
  const group = (i) => first + Math.floor(i/10)
  const statements = ['START TRANSACTION;']
  users.forEach((user, i) => {
    if (i%10 === 0) statements.push("INSERT INTO `session`(session_id,name,type) VALUES("+group(i)+",'Load',1);")
    statements.push('INSERT INTO user_session(user_id,session_id) VALUES('+user.userId+','+group(i)+');')
  })
  statements.push('INSERT INTO user_session(user_id,session_id) VALUES('+users[0].userId+',100);', 'COMMIT;')
  sql(statements.join('\n'))
  for (let i=0; i<users.length; i+=10) await Promise.all(users.slice(i,i+10).map(connect))
  console.log('100 connections ready in 10 isolated groups')
  const beat = setInterval(() => connections.forEach((ws) => ws.send('ping')), 20000)
  const search = async () => {
    const start = performance.now()
    try {
      const page = await request(28101, 'message/search', {sessionId:'100',keyword:'评审',limit:20}, users[0].accessToken)
      assert.equal(page.items.length,20)
      searches.push(performance.now()-start)
    } catch { failedSearches++ }
  }
  try {
    await search()
    const jobs = []
    const start = performance.now()
    for (let n=0; n<seconds*20; n++) {
      const i = n % connections.length
      const key = 'load_' + run + '_' + n
      const data = JSON.stringify({
        type:0, sessionType:1, sessionId:String(group(i)), senderId:users[i].userId,
        clientMessageId:key, body:{content:'批量消息 ' + n}
      })
      pending.set(key, performance.now())
      connections[i].send(data)
      if (n%20 === 0) jobs.push(search())
      if (n%1200 === 1199) console.log('Sent',n+1,'outstanding',pending.size)
      await wait(Math.max(0,start+50*(n+1)-performance.now()))
    }
    await Promise.all(jobs)
    for (let i=0; i<100 && (pending.size || received<seconds*200); i++) await wait(150)
    const committed = Number(sql('SELECT COUNT(*) FROM message WHERE session_id BETWEEN '+first+' AND '+(first+9)))
    console.log({ackMs:summary(acks), searchMs:summary(searches), committed, received, closed, rejected, failedSearches})
    assert.equal(acks.length,seconds*20)
    assert.equal(committed,seconds*20)
    assert.equal(received,seconds*200)
    assert.equal(searches.length,seconds+1)
    assert.equal(closed+rejected+failedSearches,0)
  } finally {
    clearInterval(beat)
  }
}

try { await runLoad() } finally { connections.forEach((ws) => ws.close()) }
