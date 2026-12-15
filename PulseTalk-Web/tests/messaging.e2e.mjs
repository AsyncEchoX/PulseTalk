// Opt-in local integration test (Node 22+). Two demo accounts must already be friends.
// The test recalls its own ordinary messages. It never sends a red packet or calls the model.
import assert from 'node:assert/strict'
import { testPng } from './test-image.mjs'
import { call, login, eventually, connect, sockets } from './local-chat.mjs'

async function test() {
  const [a,b] = await Promise.all([login(1),login(2)])
  const contacts = await call(a, '/contact/' + a.userId + '/friend?pageNum=1&pageSize=100', null,'GET')
  const sessionId = contacts.list.find((f) => f.userId === b.userId)?.sessionId
  assert.ok(sessionId, 'Demo contacts need an active session')
  const [sender, recipient] = await Promise.all([connect(a), connect(b)])
  const sync = (afterSeq) => call(b, '/message/sync', { cursors:[{ sessionId, afterSeq }] })
  const baseSeq = (await sync())[0].nextSeq
  const key = crypto.randomUUID()
  const text = '可靠性验证 ' + key
  const command = {
    sessionId, senderId: a.userId, receiverId: b.userId, sessionType: 0, type: 0,
    clientMessageId: key, body: { content: text }
  }
  const search = () => call(b, '/message/search', {sessionId,keyword:text,types:[0]})
  for (let i=0; i<10; ++i) sender.send(command)
  const ack = await eventually(() => sender.frames.find((f) => f.event === 'msg.ack' && f.clientMessageId === key), 'commit ACK')
  const messageId = ack.messageId
  const original = { sessionId,messageId }
  const rows = recipient.frames
  await eventually(() => rows.find((f) => f.messageId === messageId), 'recipient push')
  assert.equal((await search()).items.length,1)
  const receipts = await call(a, '/message/receipts',{items:[{sessionId,clientMessageId:key}]})
  assert.equal(receipts[0].message.messageId,messageId)
  const event = (await sync(baseSeq))[0].events.filter((e) => e.message.messageId === messageId)
  assert.equal(event.length,1)
  assert.equal((await call(b, '/message/context',original)).items.some((m) => m.messageId === messageId),true)
  sender.send({...command,body:{content:'请求冲突'}})
  await eventually(() => sender.frames.some((f) => f.event === 'msg.rejected' && f.clientMessageId === key),'conflict')
  assert.equal(rows.filter((f) => f.messageId === messageId && f.event === 'msg.created').length,1)
  console.log('PASS commit, replay, unique push, receipts, search, anchor and conflicting retry')
  await call(b,'/message/favorites/'+messageId,null,'PUT')
  await call(b,'/message/favorites/'+messageId,null,'PUT')
  const favorites = () => call(b,'/message/favorites',null,'GET')
  assert.equal((await favorites()).items.filter((m)=>m.messageId === messageId).length,1)
  await assert.rejects(call(b,'/message/recall',original))
  const replyKey=crypto.randomUUID()
  sender.send({...command,clientMessageId:replyKey,body:{content:'引用验证',replyId:messageId}})
  const reply=await eventually(()=>recipient.frames.find((f)=>f.message?.clientMessageId===replyKey),'reply')
  assert.equal(reply.message.replyPreview, text)
  const forward={sourceSessionId:sessionId,sourceMessageId:messageId,targetSessionId:sessionId,clientMessageId:crypto.randomUUID()}
  const copy=await call(a,'/message/forward',forward)
  assert.equal((await call(a,'/message/forward',forward)).messageId,copy.messageId)
  await call(a,'/message/recall',original)
  await call(a,'/message/recall',original)
  await eventually(()=>rows.some((f)=>f.event==='msg.recalled' && f.messageId===messageId),'recall event')
  assert.equal((await search()).items.length,1,'only the independent copy survives')
  await assert.rejects(call(b,'/message/context',original))
  const boundary = await call(b,'/message/context',{...original, before:0, after:1})
  assert.ok(boundary.items[0].recalled && !boundary.items[0].body.content)
  assert.ok(!(await favorites()).items.some((m)=>m.messageId===messageId))
  const history=await call(b,'/message/history',{sessionId,beforeTime:Date.now()+60000,limit:30})
  assert.equal(history.find((m)=>m.messageId===reply.messageId)?.replyPreview,'原消息已撤回')
  assert.ok(!history.find((m)=>m.messageId===messageId)?.body.content)
  for (const id of [copy.messageId,reply.messageId]) await call(a,'/message/recall',{sessionId,messageId:id})
  assert.equal((await search()).items.length,0)
  console.log('PASS quote, favorite, forward, access control, recall and invalidation')

  // A chat object can only be read through a current message. A forward owns a separate copy.
  const filename='chat_'+a.userId+'_'+Date.now()+'_test.png'
  const {uploadUrl,downloadUrl}=await call(a,'/user/uploadUrl?fileName='+filename,null,'GET')
  const png=testPng()
  assert.ok((await fetch(uploadUrl,{method:'PUT',body:png,headers:{'Content-Type':'image/png'}})).ok)
  const read=(user,reference,id)=>call(user,'/user/media/read-url',{sessionId,reference,messageId:id})
  assert.ok(!(await read(a,downloadUrl)))
  const imgCommand={...command,type:1,body:{content:downloadUrl},clientMessageId:crypto.randomUUID()}
  sender.send(imgCommand)
  const img=await eventually(()=>rows.find(f=>f.message?.clientMessageId===imgCommand.clientMessageId),'image')
  const signed=await read(b,downloadUrl,img.messageId)
  assert.ok(signed?.url)
  assert.deepEqual(Buffer.from(await (await fetch(signed.url)).arrayBuffer()),png)
  const imageCopy={...forward,sourceMessageId:img.messageId,clientMessageId:crypto.randomUUID()}
  const saved=await call(a,'/message/forward',imageCopy)
  assert.equal((await call(a,'/message/forward',imageCopy)).messageId,saved.messageId)
  const copied=await eventually(()=>rows.find(f=>f.messageId===saved.messageId),'forwarded image')
  const dest=copied.message.body.content
  assert.notEqual(dest,downloadUrl)
  assert.ok(!(await read(b,downloadUrl,saved.messageId)))
  const bad=crypto.randomUUID()
  sender.send({...imgCommand,clientMessageId:bad,body:{content:downloadUrl.replace('chat_'+a.userId,'chat_'+b.userId)}})
  await eventually(()=>sender.frames.some(f=>f.clientMessageId===bad && f.event==='msg.rejected'),'foreign image')
  await call(a,'/message/recall',{sessionId,messageId:img.messageId})
  assert.ok(!(await read(a,downloadUrl)))
  assert.ok(!(await read(b,downloadUrl,img.messageId)))
  const independent=await read(b,dest,saved.messageId)
  assert.deepEqual(Buffer.from(await (await fetch(independent.url)).arrayBuffer()),png)
  await call(a,'/message/recall',{sessionId,messageId:saved.messageId})
  assert.ok(!(await read(b,dest,saved.messageId)))
  console.log('PASS private image, independent forwarding and revocation of new download grants')
}
try { await test() } finally { for (const ws of sockets) ws.close() }
