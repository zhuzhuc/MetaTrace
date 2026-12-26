import {unzipSync, zipSync, unzlibSync, strFromU8, strToU8} from 'fflate'
import {PDFDocument,PDFDict,PDFName,PDFRawStream,PDFString,PDFHexString,decodePDFRawStream} from 'pdf-lib'
import exif from 'piexifjs'

type Values = Record<string,string>
const unsupported = '文件结构不受支持，请用桌面端检查'
function valid(ok:unknown): asserts ok {
  if (!ok) throw Error(unsupported)
}
export const MiB = 1024 * 1024
export const maxBytes = 100 * MiB
export const chunkOptions = [1, 2, 4, 8] as const

// The PDF and ZIP parsers require random access. Fill a single buffer, never
// concatenate a second file-sized list of chunks. JPEG needs only the header.
export async function inspectFile(file:Blob, format:string, chunkMiB:number,
  signal:AbortSignal, progress:(percent:number)=>void, remove:string[]=[]){
  valid(file.size > 0 && file.size <= maxBytes && chunkOptions.some(n=>n===chunkMiB))
  const length = format==='JPEG' ? Math.min(file.size, 4*MiB) : file.size
  const bytes = new Uint8Array(length)
  let used=0, marker=2, headerEnd=0
  while(used<length){
    signal.throwIfAborted()
    const end=Math.min(used+chunkMiB*MiB,length)
    const chunk=await file.slice(used,end).arrayBuffer()
    signal.throwIfAborted()
    valid(chunk.byteLength===end-used)
    bytes.set(new Uint8Array(chunk),used)
    used=end
    if(format==='JPEG'){
      while(marker+4<=used){
        valid(bytes[marker]===255)
        while(marker+1<used && bytes[marker+1]===255) marker++
        if(marker+2>used) break
        const code=bytes[marker+1]
        if(code===0xda){ headerEnd=marker+2; break }
        if(code===0x01 || (code>=0xd0 && code<=0xd9)){ marker+=2; continue }
        if(marker+4>used) break
        const size=bytes[marker+2]*256+bytes[marker+3]
        valid(size>=2)
        marker+=size+2
      }
      if(headerEnd)break
    }
    progress(Math.floor(100*used/length))
  }
  valid(format!=='JPEG'||headerEnd>0)
  progress(100)
  signal.throwIfAborted()
  const {values,output}=await inspect(headerEnd?bytes.subarray(0,headerEnd):bytes,format,remove)
  signal.throwIfAborted()
  if(!remove.length)return {values}
  const parts:BlobPart[]=[output as Uint8Array<ArrayBuffer>]
  if(headerEnd)parts.push(file.slice(headerEnd))
  const copy=new Blob(parts,{type:file.type})
  valid(copy.size<=maxBytes)
  return {values,copy}
}

async function inspect(bytes:Uint8Array, format:string, remove:string[]=[]){
  const values:Values={}
  const take=(key:string,value:string)=>{
    const text=value.trim()
    if(!text)return false
    if(!values[key])values[key]=text
    else if(values[key]!==text)values[key]+=' / '+text
    return remove.includes(key)
  }
  let output=bytes
  if(format==='JPEG'){
    valid(bytes[0]===255 && bytes[1]===216 && bytes[2]===255)
    let binary=''
    for(let i=0;i<bytes.length;i+=16384)binary+=String.fromCharCode(...bytes.subarray(i,i+16384))
    valid(!binary.includes('http://ns.adobe.com/xap/') && binary.split('Exif\0\0').length<=2)
    const data=exif.load(binary)
    for(const [group,tag,key] of [['0th',315,'author'],['0th',271,'camera_make'],['0th',272,'device_model'],['Exif',36867,'capture_time']] as const){
      const v=data[group][tag]
      if(v && take(key,String(v)))delete data[group][tag]
    }
    const gps=data.GPS
    if(Object.keys(gps).length){
      const coord=(index:number)=>gps[index].map(([a,b]:number[],i:number)=>(a/b).toString()+['°','′','″'][i]).join(' ')+' '+(gps[index-1]||'')
      if(take('gps',gps[2] && gps[4]?coord(2)+' · '+coord(4):'GPS 标签'))data.GPS={}
    }
    if(remove.length)output=Uint8Array.from(exif.insert(exif.dump(data),binary) as string,c=>c.charCodeAt(0))
  }else if(format==='PNG'){
    const sig=[0x89,0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a]
    valid(bytes.length>33 && sig.every((b,i)=>bytes[i]===b))
    const dv=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength)
    const outChunks:Uint8Array[]=[bytes.subarray(0,8)]
    let pos=8, sawIhdr=false, sawIend=false
    const kwMap:Values={author:'author',artist:'author',creator:'author',software:'software',source:'software',application:'software',title:'title',description:'subject',comment:'subject',subject:'subject','creation time':'created_time',date:'created_time',created:'created_time',camera:'device_model',model:'device_model',device:'device_model',make:'camera_make',gps:'gps',location:'gps'}
    while(pos+12<=bytes.length){
      const len=dv.getUint32(pos,false)
      valid(len<=bytes.length && pos+12+len<=bytes.length)
      const type=String.fromCharCode(bytes[pos+4],bytes[pos+5],bytes[pos+6],bytes[pos+7])
      const data=bytes.subarray(pos+8,pos+8+len)
      const fullChunk=bytes.subarray(pos,pos+12+len)
      pos+=12+len
      if(type==='IHDR')sawIhdr=true
      let drop=false
      if(type==='tEXt'){
        const nul=data.indexOf(0)
        if(nul>0){
          const kw=strFromU8(data.subarray(0,nul),true).trim().toLowerCase()
          const val=strFromU8(data.subarray(nul+1),true).trim()
          if(kwMap[kw] && val && take(kwMap[kw],val))drop=true
        }
      }else if(type==='zTXt'){
        const nul=data.indexOf(0)
        if(nul>0 && nul+2<=data.length && data[nul+1]===0){
          const kw=strFromU8(data.subarray(0,nul),true).trim().toLowerCase()
          if(kwMap[kw]){
            try{
              const val=strFromU8(unzlibSync(data.subarray(nul+2))).trim()
              if(val && take(kwMap[kw],val))drop=true
            }catch{ /* ignore corrupt zTXt */ }
          }
        }
      }else if(type==='iTXt'){
        const nul1=data.indexOf(0)
        if(nul1>0 && nul1+3<=data.length){
          const kwRaw=strFromU8(data.subarray(0,nul1),true).trim()
          const compFlag=data[nul1+1], compMethod=data[nul1+2]
          const nul2=data.indexOf(0,nul1+3)
          const nul3=nul2>=0?data.indexOf(0,nul2+1):-1
          if(nul3>=0){
            let text=''
            try{
              text=compFlag===0?new TextDecoder('utf-8').decode(data.subarray(nul3+1)):(compMethod===0?new TextDecoder('utf-8').decode(unzlibSync(data.subarray(nul3+1))):'')
            }catch{ text='' }
            if(kwRaw.toLowerCase()==='xml:com.adobe.xmp'){
              if(text.includes('creator')||text.includes('Author')){ if(take('author','XMP 作者信息'))drop=true }
              if(text.includes('CreatorTool')||text.includes('Software')){ if(take('software','XMP 生成软件'))drop=true }
            }else{
              const kw=kwRaw.toLowerCase()
              if(kwMap[kw] && text.trim() && take(kwMap[kw],text.trim()))drop=true
            }
          }
        }
      }else if(type==='tIME' && data.length===7){
        const y=(data[0]<<8)|data[1], m=data[2], d=data[3], h=data[4], mi=data[5], s=data[6]
        const pad=(n:number)=>String(n).padStart(2,'0')
        if(take('created_time',`${y}-${pad(m)}-${pad(d)} ${pad(h)}:${pad(mi)}:${pad(s)}`))drop=true
      }else if(type==='eXIf' && data.length>=8){
        try{
          let bin='Exif\0\0'
          for(let i=0;i<data.length;i+=16384)bin+=String.fromCharCode(...data.subarray(i,i+16384))
          const fakeJpg='\xff\xd8\xff\xe1'+String.fromCharCode(((bin.length+2)>>8)&0xff,(bin.length+2)&0xff)+bin+'\xff\xd9'
          const ed=exif.load(fakeJpg)
          let removeExif=false
          for(const [group,tag,key] of [['0th',315,'author'],['0th',271,'camera_make'],['0th',272,'device_model'],['Exif',36867,'capture_time']] as const){
            const v=ed[group][tag]
            if(v && take(key,String(v)))removeExif=true
          }
          if(Object.keys(ed.GPS).length && take('gps','GPS 标签'))removeExif=true
          if(removeExif)drop=true
        }catch{ /* keep unreadable eXIf safe */ }
      }
      if(!drop && remove.length)outChunks.push(fullChunk)
      if(type==='IEND'){ sawIend=true; break }
    }
    valid(sawIhdr && sawIend)
    if(remove.length){
      const total=outChunks.reduce((s,c)=>s+c.length,0)
      const merged=new Uint8Array(total)
      let off=0
      for(const c of outChunks){ merged.set(c,off); off+=c.length }
      output=merged
    }
  }else if(format==='PDF'){
    valid(strFromU8(bytes.slice(0,5))==='%PDF-')
    const doc=await PDFDocument.load(bytes,{updateMetadata:false})
    const name=PDFName.of
    valid(doc.getPageCount()>0 && !doc.catalog.has(name('Perms')))
    for(const [,o] of doc.context.enumerateIndirectObjects()){
      if(o instanceof PDFDict)valid(!o.has(name('ByteRange')) && o.get(name('FT'))!==name('Sig'))
    }
    const info=doc.context.lookup(doc.context.trailerInfo.Info)
    if(info instanceof PDFDict){
      for(const [tag,key] of Object.entries({Author:'author',Creator:'software',Producer:'software',CreationDate:'created_time'})){
        const v=info.lookup(name(tag))
        if(!v)continue
        valid(v instanceof PDFString || v instanceof PDFHexString)
        if(take(key,v.decodeText()))info.delete(name(tag))
      }
    }
    const meta=doc.catalog.lookup(name('Metadata'))
    if(meta){
      valid(meta instanceof PDFRawStream && !meta.dict.has(name('Filter')))
      const raw=decodePDFRawStream(meta).decode()
      const xml=editXML(raw,{creator:'author',CreatorTool:'software',Producer:'software',CreateDate:'created_time'},take,true)
      if(remove.length){ const ref=doc.context.getObjectRef(meta); valid(ref); doc.context.assign(ref,PDFRawStream.of(meta.dict,xml)) }
    }
    if(remove.length)output=await doc.save({useObjectStreams:false,updateFieldAppearances:false})
  }else{
    const parts:Values={DOCX:'word/document.xml',PPTX:'ppt/presentation.xml',XLSX:'xl/workbook.xml'}
    valid(parts[format] && bytes[0]===80 && bytes[1]===75)
    let size=0
    const names=new Set<string>()
    const properties=["docProps/core.xml","docProps/custom.xml","docProps/app.xml"]
    const files=unzipSync(bytes,{filter:f=>{
      size+=f.originalSize
      valid(size<=160*MiB && names.size<5000 && !names.has(f.name) && !/vbaProject|_xmlsignatures|(^|\/)\.\.\//i.test(f.name))
      names.add(f.name)
      if(properties.includes(f.name))valid(f.originalSize<4000000)
      // Only inflate unrelated media when actually writing the new archive.
      return remove.length>0 || properties.includes(f.name)
    }})
    valid(names.has(parts[format]) && names.has('[Content_Types].xml'))
    for(const path of properties){
      if(files[path])files[path]=new Uint8Array(editXML(files[path],{creator:'author',lastModifiedBy:'last_modified_by',Company:'company',Application:'software',created:'created_time',ComputerName:'machine_name',MachineName:'machine_name'},take,false))
    }
    if(remove.length){
      const entries:Record<string,Uint8Array|[Uint8Array,{level:0|1|3}]>={}
      for(const [name,data] of Object.entries(files)){
        // Store pre-compressed media verbatim to keep large Office files fast in-browser.
        const precompressed=/\.(jpe?g|png|gif|webp|mp4|m4a|mp3|zip|gz|woff2?)$/i.test(name)
        entries[name]=precompressed?[data,{level:0}]:[data,{level:3}]
      }
      output=zipSync(entries)
    }
  }
  return {values,output}
}

function editXML(raw:Uint8Array,map:Values,take:(key:string,text:string)=>boolean,xmp:boolean){
  valid(raw.length<4000000)
  const text=new TextDecoder('utf-8',{fatal:true}).decode(raw)
  valid(!/<!DOCTYPE/i.test(text))
  const xml=new DOMParser().parseFromString(text,'application/xml')
  valid(!xml.querySelector('parsererror'))
  let changed=false
  for(const node of Array.from(xml.getElementsByTagName('*'))){
    const tag=node.localName==='property'?node.getAttribute('name')||'':node.localName
    if(Object.hasOwn(map,tag) && take(map[tag],node.textContent||'')){
      node.remove()
      changed=true
    }
    if(xmp)for(const attr of Array.from(node.attributes)){
      if(Object.hasOwn(map,attr.localName) && take(map[attr.localName],attr.value)){
        node.removeAttributeNode(attr)
        changed=true
      }
    }
  }
  return changed?strToU8(new XMLSerializer().serializeToString(xml)):raw
}
