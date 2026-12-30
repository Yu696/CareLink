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
  const input=JSON.parse(body.messages.at(-1).content)
  if(input.text==='DEMO_OFFLINE'){res.writeHead(503);res.end();return}
  if(input.text==='DEMO_URGENT 腹痛' && input.screeningHints.reference.length){
    res.writeHead(200,{'content-type':'application/json'})
    res.end(JSON.stringify({choices:[{finish_reason:'stop',message:{content:JSON.stringify({
      riskLevel:'URGENT',riskReasonCode:'SEVERITY',evidenceRefs:['E1','E99'],missingInformation:['ONSET','UNKNOWN_FIELD']
    })}}]}))
    return
  }
  const output=body.messages[0].content.includes('deptId') ?
    {directionIds:input.knowledge.some(row=>row.ref==='R8101')?['R8101']:[],departments:[{deptId:'K1',rank:1}],doctors:[{deptId:'K1',doctorId:'D1',rank:1}]} :
    {symptoms:(input.text==='仅作测试的虚构描述'?['鼻塞','流涕']:['虚构症状']).map(symptomName=>({symptomName,presenceStatus:'PRESENT'})),riskLevel:body.messages.at(-1).content.includes('DEMO_STOP')?'EMERGENCY':'ROUTINE',
      followUp:input.text==='DEMO_ASK'?'DURATION':'NONE'}
  res.writeHead(200,{'content-type':'application/json'})
  res.end(JSON.stringify({choices:[{finish_reason:'stop',message:{content:JSON.stringify(output)}}]}))
}).listen(18169,'127.0.0.1')
