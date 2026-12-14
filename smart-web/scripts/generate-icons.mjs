// Code-drawn icon rasterization; no external image, font, network, or dependency.
import { mkdirSync, writeFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { deflateSync } from 'node:zlib'
const directory = process.argv[2] || fileURLToPath(new URL('../public/icons/', import.meta.url))
mkdirSync(directory, { recursive: true })
function crc32(buffer) { let crc = 0xffffffff; for (const value of buffer) { crc ^= value; for (let bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1)) } return (crc ^ 0xffffffff) >>> 0 }
function chunk(name, data) { const kind = Buffer.from(name), length = Buffer.alloc(4), crc = Buffer.alloc(4); length.writeUInt32BE(data.length); crc.writeUInt32BE(crc32(Buffer.concat([kind, data]))); return Buffer.concat([length, kind, data, crc]) }
function distance(x, y, ax, ay, bx, by) { const length = (bx-ax)**2+(by-ay)**2, ratio = Math.max(0,Math.min(1,((x-ax)*(bx-ax)+(y-ay)*(by-ay))/length)); return Math.hypot(x-ax-ratio*(bx-ax),y-ay-ratio*(by-ay)) }
function color(x, y) {
  const mix=(x+y)/1024
  let out=[54-19*mix,120-58*mix,139-41*mix]
  if (x>=100 && x<=412 && y>=152 && y<=372 && Math.hypot(Math.max(128-x,0,x-384),Math.max(180-y,0,y-344))<=28) out=[245,251,255]
  if (Math.min(distance(x,y,105,175,256,287),distance(x,y,256,287,407,175))<=9) out=[50,105,129]
  if (Math.hypot(x-396,y-132)<=47) out=[146,214,184]
  if (Math.min(distance(x,y,376,133,390,147),distance(x,y,390,147,417,117))<=5) out=[36,89,101]
  return out
}
for (const [size, name] of [[192,'icon-192.png'],[512,'icon-512.png'],[180,'apple-touch-icon.png']]) {
  const pixels=Buffer.alloc((size*4+1)*size)
  for(let y=0;y<size;y++)for(let x=0;x<size;x++) {
    const rgba=[0,0,0], index=y*(size*4+1)+1+x*4
    for(const sx of [.25,.75])for(const sy of [.25,.75])color((x+sx)*512/size,(y+sy)*512/size).forEach((v,i)=>rgba[i]+=v/4)
    rgba.forEach((v,i)=>pixels[index+i]=Math.round(v));pixels[index+3]=255
  }
  const header=Buffer.alloc(13);header.writeUInt32BE(size);header.writeUInt32BE(size,4);header[8]=8;header[9]=6
  writeFileSync(resolve(directory,name),Buffer.concat([Buffer.from([137,80,78,71,13,10,26,10]),chunk('IHDR',header),chunk('IDAT',deflateSync(pixels)),chunk('IEND',Buffer.alloc(0))]))
  console.log(`${name}: ${size}x${size}`)
}
