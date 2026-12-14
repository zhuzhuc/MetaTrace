import {unzipSync, zipSync, strFromU8, strToU8} from 'fflate'
import {PDFDocument,PDFDict,PDFName,PDFRawStream,PDFString,PDFHexString,decodePDFRawStream} from 'pdf-lib'
import exif from 'piexifjs'

type Values = Record<string,string>
const unsupported = '文件结构不受支持，请用桌面端检查'
function valid(ok:unknown): asserts ok {
  if (!ok) throw Error(unsupported)
}
export async function inspect(bytes:Uint8Array, format:string, remove:string[]=[]){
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
    const files=unzipSync(bytes,{filter:f=>{
      size+=f.originalSize
      valid(size<80000000 && names.size<5000 && !names.has(f.name) && !/vbaProject|_xmlsignatures|(^|\/)\.\.\//i.test(f.name))
      names.add(f.name)
      return true
    }})
    valid(files[parts[format]] && files['[Content_Types].xml'])
    for(const path of ['docProps/core.xml','docProps/custom.xml','docProps/app.xml']){
      if(files[path])files[path]=new Uint8Array(editXML(files[path],{creator:'author',lastModifiedBy:'last_modified_by',Company:'company',Application:'software',created:'created_time',ComputerName:'machine_name',MachineName:'machine_name'},take,false))
    }
    if(remove.length)output=zipSync(files,{level:3})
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
