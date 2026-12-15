// Opt in explicitly. This test adds two demo chat turns and calls a billable model.
import { testPng } from './test-image.mjs'
import assert from 'node:assert/strict'
import { call, login, eventually, connect, sockets } from './local-chat.mjs'

if (!process.argv.includes('--live')) throw new Error('Pass --live to run the paid model test.')

async function test() {
  const a=await login(1)
  const ids=await call(a,'/user/get/sessions?userId='+a.userId,null,'GET')
  let sessionId
  for(const id of ids) {
    const people=await call(a,'/user/get/receivers?sessionId='+id,null,'GET')
    if (people.map(String).includes('111111111')) { sessionId=id; break }
  }
  assert.ok(sessionId)
  const { frames,send }=await connect(a)
  const filename='chat_'+a.userId+'_'+Date.now()+'_shape.png'
  const {uploadUrl,downloadUrl}=await call(a,'/user/uploadUrl?fileName='+filename,null,'GET')
  assert.ok((await fetch(uploadUrl,{method:'PUT',body:testPng(),headers:{'Content-Type':'image/png'}})).ok)
  async function ask(type,body) {
    const key=crypto.randomUUID()
    send({sessionId,receiverId:'111111111',sessionType:2,type,clientMessageId:key,body})
    const ack=await eventually(()=>frames.find(f=>f.clientMessageId===key && f.event==='msg.ack'),'question ACK')
    console.log('Question committed',ack.messageId)
    const match=f=>String(f.runId)===String(ack.messageId)
    const end=await eventually(()=>frames.find(f=>match(f) && ['ai.done','ai.error'].includes(f.event)),'generation',155000)
    const deltas=frames.filter(f=>match(f) && f.event==='ai.delta')
    console.log(end.event,end.code || '',deltas.length,'chunks')
    assert.equal(end.event,'ai.done')
    assert.ok(deltas.length)
    const [row]=await call(a,'/message/ai/status',{sessionId,questionMessageId:ack.messageId})
    assert.equal(row.state,'DONE')
    assert.equal(row.answer.body.content,deltas.map(f=>f.text).join(''))
    return {id:ack.messageId,text:row.answer.body.content}
  }
  const first=await ask(1,{content:downloadUrl,caption:'请只用中文回答图中背景是什么颜色，不描述其他内容。'})
  assert.match(first.text,/黄/)
  const second=await ask(0,{content:'请重新看这张图，用完整的一句话说出中间图形的颜色和形状。',imageContextMessageId:first.id})
  assert.match(second.text,/蓝/)
  assert.match(second.text,/圆/)
  console.log('PASS original image, follow-up detail and equality of streaming and persisted answers')
}
try { await test() } finally { for (const ws of sockets) ws.close() }
