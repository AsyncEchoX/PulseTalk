// Exercise the real Pinia store through Vite. Only the network and browser storage are replaced.
import assert from 'node:assert/strict'
import { after, beforeEach, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { setImmediate as tick } from 'node:timers/promises'
import { createPinia, setActivePinia } from 'pinia'
import { createServer } from 'vite'

const doubles = {
  '@/api': 'export const getHistoryMessages=()=>[], getOfflineMessages=()=>({})',
  '@/api/conversation': `
    export const syncChanges=(c)=>globalThis.transport.sync(c)
    export const receipts=(items)=>globalThis.transport.receipts(items)
    export const getRuns=(sid,id)=>globalThis.transport.runs(sid,id)
    export const changeRun=()=>{}
  `,
  '@/stores/user': 'export const useUserStore=()=>({userId:"10"})',
  '@/stores/websocket': `export const useWebSocketStore=()=>({
    reliable:true, sendJson(msg){globalThis.transport.sent.push(msg);return true}
  })`,
  '@/stores/friend': 'export const useFriendStore=()=>({})',
  '@/utils/pending': `
    export const restorePending=async()=>[], dropPending=()=>{}, savePending=()=>{}, clearPending=()=>{}
  `,
  '@/composables/useMediaUrl': 'export const clearMediaUrlCache=()=>{}'
}
const vite = await createServer({
  configFile:false, appType:'custom', server:{middlewareMode:true, hmr:false, watch:null},
  optimizeDeps:{noDiscovery:true},
  plugins:[{
    name:'chat-test',
    resolveId(id) {
      if (id in doubles) return '\0'+id
      if (id.startsWith('@/')) return fileURLToPath(new URL('../src/'+id.slice(2)+'.ts',import.meta.url))
    },
    load(id) { if (id.startsWith('\0')) return doubles[id.slice(1)] }
  }]
})
const { useChatStore } = await vite.ssrLoadModule('/src/stores/chat.ts')
const sid='22'
let chat
globalThis.window = {setTimeout, clearTimeout}
beforeEach(async () => {
  chat?.reset()
  globalThis.transport = {
    sent:[], receipts:async()=>[],runs:async()=>[],
    sync:async()=>[{sessionId:sid,status:'BASELINE',nextSeq:'0',snapshot:[],events:[]}]
  }
  setActivePinia(createPinia())
  chat=useChatStore()
  chat.sessions=[{sessionId:sid,sessionType:1,lastTimestamp:0,unreadCount:0,name:'test'}]
  chat.checkUpdates()
  await tick()
})
after(async () => {
  chat?.reset()
  delete globalThis.window
  delete globalThis.transport
  await vite.close()
})

function event(seq, id, content, fields={}) {
  return {event:'msg.created',sessionId:sid,seq,message:{
    sessionId:sid,sessionType:1,messageId:id,createdTime:'1800000000000',senderId:'11',
    type:0,body:{content},...fields
  }}
}
test('lost confirmation is reconciled once, duplicate and late negative ACKs cannot downgrade it', async () => {
  const session=chat.sessions[0]
  chat.sendChatMessage(session,0,'确认一次')
  const command=transport.sent[0]
  chat.failPendingSendingMessages()
  assert.equal(chat.messagesMap[sid][0].sendStatus,'confirming')
  const message={...command,createdTime:String(Date.now()),messageId:'9007199254740997'}
  transport.receipts=async()=>[{sessionId:sid,clientMessageId:command.clientMessageId,state:'PERSISTED',message}]
  chat.checkUpdates()
  await tick()
  chat.handleControl({event:'msg.created',sessionId:sid,seq:1,message})
  chat.handleControl({event:'msg.rejected',sessionId:sid,clientMessageId:command.clientMessageId,retryable:true})
  assert.equal(chat.messagesMap[sid].length,1)
  assert.equal(chat.messagesMap[sid][0].sendStatus,'sent')
  assert.equal(chat.messagesMap[sid][0].messageId,message.messageId)
  assert.equal(chat.retryMessage(chat.messagesMap[sid][0]),false)
  assert.equal(transport.sent.length,1)
})
test('a gap triggers catch-up, duplicate events and older recalls preserve the latest preview',async()=>{
  const first=event(1,'9007199254740995','甲')
  const next=event(2,'9007199254740996','乙',{body:{content:'乙',replyId:first.message.messageId},replyPreview:'甲'})
  let cursor
  transport.sync=async(c)=>{cursor=c[0].afterSeq;return [{status:'OK',sessionId:sid,nextSeq:'2',events:[first,next]}]}
  chat.handleControl(next)
  await tick()
  assert.equal(cursor,'0')
  chat.handleControl(first)
  assert.equal(chat.sessions[0].unreadCount,2)
  chat.handleControl({...first,seq:3,event:'msg.recalled',message:{...first.message,recalled:true,body:{}}})
  chat.handleIncomingChatMessage(first.message)
  assert.equal(chat.messagesMap[sid].length,2)
  assert.equal(chat.sessions[0].lastMessage,'乙')
  assert.equal(chat.messagesMap[sid][0].body.content,'')
  assert.equal(chat.messagesMap[sid][1].replyPreview,'原消息已撤回')
})
test('retry preserves its key and permanent rejection cannot be resent', () => {
  chat.sendChatMessage(chat.sessions[0],0,'重试')
  const {clientMessageId}=transport.sent[0]
  const rejected={sessionId:sid,event:'msg.rejected',clientMessageId,retryable:true}
  chat.handleControl(rejected)
  assert.equal(chat.retryMessage(chat.messagesMap[sid][0]),true)
  assert.deepEqual(transport.sent[1],transport.sent[0])
  chat.handleControl({...rejected,retryable:false})
  assert.equal(chat.retryMessage(chat.messagesMap[sid][0]),false)
})

test('two unanswered checks lead to retry, then a late ACK resolves the same bubble',async()=>{
  const timers=[]
  window.setTimeout=(fn)=>{timers.push(fn);return undefined}
  try {
    chat.sendChatMessage(chat.sessions[0],0,'确认超时')
    const {clientMessageId}=transport.sent[0]
    timers.shift()()
    await tick()
    assert.equal(chat.messagesMap[sid][0].sendStatus,'confirming')
    timers.shift()()
    await tick()
    assert.equal(chat.messagesMap[sid][0].sendStatus,'failed')
    assert.equal(transport.sent.length,1)
    chat.handleControl({event:'msg.ack',sessionId:sid,clientMessageId,messageId:'29'})
    assert.equal(chat.messagesMap[sid][0].sendStatus,'sent')
    assert.equal(chat.messagesMap[sid][0].rawPayload,undefined)
  } finally {
    window.setTimeout=setTimeout
  }
})

test('an expired cursor rebuilds a snapshot, preserves unsent bubbles and forgets a removed chat',async()=>{
  chat.activeSessionId=sid
  chat.sendChatMessage(chat.sessions[0],0,'已经送达')
  chat.sendChatMessage(chat.sessions[0],0,'待确认')
  const snapshot=[{...transport.sent[0],messageId:'401',createdTime:String(Date.now()-100)}]
  transport.sync=async()=>[{sessionId:sid,status:'RESET',nextSeq:'401',events:[],snapshot}]
  chat.checkUpdates()
  await tick()
  assert.equal(chat.activeMessages.length,2)
  assert.equal(chat.activeMessages[0].sendStatus,'sent')
  assert.equal(chat.activeMessages[1].sendStatus,'sending')
  transport.sync=async()=>[{sessionId:sid,status:'REMOVED',events:[]}]
  chat.checkUpdates()
  await tick()
  assert.equal(chat.activeSessionId,'')
  assert.equal(chat.messagesMap[sid],undefined)
  assert.equal(chat.sessions.length,0)
})
test('AI start can precede the image, recovery ignores stale chunks and scopes the photo to its session',async()=>{
  chat.activeSessionId=sid
  Object.assign(chat.sessions[0],{sessionType:2,peerUserId:'111111111'})
  const runId='9007199254740999'
  const start={sessionId:sid,runId,attempt:1}
  chat.handleControl({...start,event:'ai.start'})
  chat.handleControl(event(1,runId,'image',{senderId:'10',sessionType:2,type:1}))
  assert.equal(chat.selectedImage.messageId,runId)
  chat.activeSessionId='23'
  assert.equal(chat.selectedImage,undefined)
  chat.activeSessionId=sid
  chat.sendChatMessage(chat.sessions[0],0,'继续看图')
  assert.equal(transport.sent[0].body.imageContextMessageId,runId)
  chat.selectImage()
  chat.sendChatMessage(chat.sessions[0],0,'不再带图')
  assert.equal(transport.sent[1].body.imageContextMessageId,undefined)
  const delta={...start,event:'ai.delta',part:1,text:'甲'}
  chat.handleControl(delta)
  chat.handleControl(delta)
  assert.equal(chat.aiRuns[0].text,'甲')
  transport.runs=async()=>[{...start,state:'RUNNING',part:3,text:'甲乙丙'}]
  chat.handleControl({...delta,part:3,text:'丙'})
  await tick()
  assert.equal(chat.aiRuns[0].text,'甲乙丙')
  chat.handleControl({...start,event:'ai.cancelled'})
  chat.handleControl({...delta,part:4,text:'迟到'})
  assert.equal(chat.aiRuns[0].text,'甲乙丙')
  chat.handleControl({...delta,attempt:2,text:'第二次'})
  chat.handleControl({...delta,part:4,text:'旧尝试'})
  assert.equal(chat.aiRuns[0].text,'第二次')
  chat.handleControl(event(2,'9007199254741001','第二次',{sessionType:2,senderId:'111111111',questionMessageId:runId}))
  chat.handleControl({...delta,attempt:2,part:2})
  assert.equal(chat.aiRuns.length,0)
})
