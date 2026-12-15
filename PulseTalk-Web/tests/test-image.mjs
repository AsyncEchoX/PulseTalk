import { deflateSync, crc32 } from 'node:zlib'

export function testPng() {
  const uint = (n) => { const b = Buffer.alloc(4); b.writeUInt32BE(n); return b }
  const chunk = (type, payload) => {
    const data = Buffer.concat([Buffer.from(type),payload])
    return Buffer.concat([uint(payload.length),data,uint(crc32(data))])
  }
  const pixels=[]
  for(let y=0;y<160;y++){
    pixels.push(0)
    for(let x=0;x<160;x++) pixels.push(...((x-80)**2+(y-80)**2 < 48**2 ? [0,35,255] : [255,222,0]))
  }
  return Buffer.concat([Buffer.from('89504e470d0a1a0a','hex'),
    chunk('IHDR',Buffer.concat([uint(160),uint(160),Buffer.from([8,2,0,0,0])])),
    chunk('IDAT',deflateSync(Buffer.from(pixels))),chunk('IEND',Buffer.alloc(0))])
}
