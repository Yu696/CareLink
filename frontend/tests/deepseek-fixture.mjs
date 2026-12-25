// Only started by Playwright. No external requests and no clinical data.
import { createServer } from 'node:http'
createServer(async (req,res)=>{
  if(req.method==='GET'){res.end('ready'); return}
  if(req.url!=='/chat/completions'||req.headers.authorization!=='Bearer fixture-only'){
    res.writeHead(403); res.end();return
  }
  const chunks=[]
  for await (const part of req) chunks.push(part)
  const body=JSON.parse(Buffer.concat(chunks).toString('utf8'))
  if(body.stream){
    res.writeHead(200,{'content-type':'text/event-stream'})
    res.write('data: '+JSON.stringify({choices:[{delta:{content:'请核对演示症状'}}]})+'\n\n')
    res.end('data: {"choices":[{"delta":{},"finish_reason":"stop"}]}\n\ndata: [DONE]\n\n')
    return
  }
  const output=body.messages[0].content.includes('deptId') ?
    {departments:[{deptId:'K1',rank:1,reason:'测试科室'}],doctors:[{deptId:'K1',doctorId:'D1',rank:1,reason:'测试医生'}]} :
    {symptoms:[{symptomName:'虚构症状',presenceStatus:'PRESENT'}],riskLevel:body.messages.at(-1).content.includes('DEMO_STOP')?'EMERGENCY':'ROUTINE'}
  res.writeHead(200,{'content-type':'application/json'})
  res.end(JSON.stringify({choices:[{finish_reason:'stop',message:{content:JSON.stringify(output)}}]}))
}).listen(18169,'127.0.0.1')
