// Opt-in local live test for a text-only question. Stops one run and retries it once.
import assert from 'node:assert/strict'
import { call, login, eventually, connect, sockets } from './local-chat.mjs'

if (!process.argv.includes('--live')) throw new Error('Pass --live to opt in to paid inference.')
async function test() {
  const a=await login(1)
  const ids=await call(a,'/user/get/sessions?userId='+a.userId,null,'GET')
  let sessionId
  for(const id of ids) {
    const people=await call(a,'/user/get/receivers?sessionId='+id,null,'GET')
    if (people.map(String).includes('111111111')) { sessionId=id; break }
  }
  assert.ok(sessionId)
  const {frames,send}=await connect(a)
  const key=crypto.randomUUID()
  send({sessionId,receiverId:'111111111',sessionType:2,type:0,clientMessageId:key,
    body:{content:'请用 Markdown 表格列出 8 种常见颜色的中文名、英文名、十六进制色值和适合的应用场景。最后给一个使用 CSS 变量的代码块。无需调用任何工具。'}})
  const ack=await eventually(()=>frames.find(f=>f.event==='msg.ack' && f.clientMessageId===key),'commit')
  const id=ack.messageId
  console.log('Question', id)
  const data={sessionId,questionMessageId:id,attempt:1}
  const status=async()=> (await call(a,'/message/ai/status',data))[0]
  const first=await eventually(()=>frames.find(f=>f.runId===id && ['ai.delta','ai.error'].includes(f.event)),'first chunk',125000)
  assert.equal(first.event,'ai.delta')
  const stop=await call(a,'/message/ai/cancel',data)
  assert.ok(stop,'should be cancellable after first token')
  assert.equal((await status()).state,'CANCELLED')
  assert.equal(await call(a,'/message/ai/retry',data),true)
  assert.equal(await call(a,'/message/ai/retry',data),false)
  const done=await eventually(()=>frames.find(f=>f.runId===id && ['ai.done','ai.error'].includes(f.event)),'final answer',155000)
  assert.equal(done.event,'ai.done')
  const row=await status()
  assert.equal(row.attempt,2)
  const chunks=frames.filter(f=>f.runId===id && f.attempt===2 && f.event==='ai.delta')
  console.log('Retried answer',chunks.length,'chunks')
  assert.ok(chunks.length>1)
  assert.equal(chunks.map(f=>f.text).join(''),row.answer.body.content)
  const history=await call(a,'/message/history',{sessionId,beforeTime:Date.now()+60000,limit:30})
  assert.equal(history.filter(m=>m.questionMessageId===id).length,1)
  console.log('PASS text streaming, cancellation, retry, stale retry denial, exactly one committed answer')
}
try { await test() } finally { for (const ws of sockets) ws.close() }
