"use strict";
const $=id=>document.getElementById(id);
let mode="rag", paths=[], busy=false, asking=false;
const node=(tag,text,cls)=>{const n=document.createElement(tag);if(text!==undefined)n.textContent=text;if(cls)n.className=cls;return n;};
async function api(path,opts={}) {
  const response=await fetch(path,{...opts,headers:{...(opts.body?{"Content-Type":"application/json"}:{}),...opts.headers}});
  const result=await response.json().catch(()=>({error:"Invalid server response"}));
  if(!response.ok)throw new Error(result.error||"Request failed ("+response.status+")");
  return result;
}
function notice(text,error=false){$("indexMessage").textContent=text;$("indexMessage").classList.toggle("error",error);}
function setStatus(s){
  $("indexState").textContent=s.indexed?"Indexed":"Not indexed";$("indexState").classList.toggle("neutral",!s.indexed);
  $("repoName").textContent=s.name||"—";$("revision").textContent=s.revision||"Not indexed";
  $("filesCount").textContent=s.files||0;$("chunkCount").textContent=s.chunks||0;$("embeddingCount").textContent=s.vectors||0;
  $("searchMode").textContent=s.vectors?"Hybrid retrieval":"Keyword retrieval";
  if(s.indexed)notice(s.note+(s.truncated?" Index reached a safety limit.":"")+" · "+s.skipped+" files skipped.");
}
async function index(demo){
  if(busy||asking)return;busy=true;$("indexBtn").disabled=$("demoBtn").disabled=$("askBtn").disabled=true;
  notice("Indexing repository… "+($("semantic").checked?"Embedding may take several minutes.":""));
  try{
    const semantic=$("semantic").checked;
    const res=demo?await api("/api/demo?semantic="+semantic,{method:"POST"}):await api("/api/index",{method:"POST",body:JSON.stringify({path:$("path").value,semantic})});
    setStatus(res);resetConversation();if(!$("filesPanel").hidden)await loadFiles();if(!$("commitsPanel").hidden)await loadCommits();
  }catch(e){notice(e.message,true);}finally{busy=false;$("indexBtn").disabled=$("demoBtn").disabled=$("askBtn").disabled=false;}
}
function resetConversation(){
  [...$("conversation").children].filter(n=>n.id!=="welcome").forEach(n=>n.remove());$("welcome").hidden=false;
}
$("indexForm").addEventListener("submit",e=>{e.preventDefault();index(false);});
$("demoBtn").addEventListener("click",()=>index(true));
document.querySelectorAll("[data-mode]").forEach(b=>b.addEventListener("click",()=>{mode=b.dataset.mode;document.querySelectorAll("[data-mode]").forEach(x=>x.classList.toggle("selected",x===b));$("modeHelp").textContent={rag:"AI answer · requires ANTHROPIC_API_KEY",search:"Search only · local, works without a key",agent:"Agent tools · requires ANTHROPIC_API_KEY"}[mode];showAiNotice();}));
document.querySelectorAll("[data-question]").forEach(b=>b.addEventListener("click",()=>{$("question").value=b.dataset.question;$("question").focus();}));
function message(role,text){
  $("welcome").hidden=true;const div=node("div",undefined,"message "+(role==="You"?"user":"assistant"));
  div.append(node("div",role,"role"),node("div",text,"bubble"));$("conversation").append(div);div.scrollIntoView({block:"nearest"});return div;
}
/** Shows each evidence item as an expandable block labelled with the server-assigned id; returns Map id -> details element. */
function addSources(parent,sources){
  const found=new Map();
  if(!sources?.length)return found;parent.append(node("div","Retrieved source evidence","source-title"));
  sources.forEach((s,i)=>{const id=s.id||"S"+(i+1);const details=node("details",undefined,"source");details.dataset.sourceId=id;
    details.append(node("summary","["+id+"] "+s.path+":"+s.startLine+"–"+s.endLine),node("pre",s.content));parent.append(details);
    if(!found.has(id))found.set(id,details);
  });
  return found;
}
/** Renders a model answer as safe Markdown (DOM construction only) and links [S#] citations to the evidence blocks. */
function renderAnswer(bubble,text,found){
  const resolve=id=>found.has(id)?()=>{const d=found.get(id);d.open=true;d.classList.add("flash");d.scrollIntoView({block:"nearest"});setTimeout(()=>d.classList.remove("flash"),1500);}:null;
  bubble.replaceChildren();bubble.classList.add("markdown");
  CTFMarkdown.render(document,bubble,CTFMarkdown.parse(text),resolve);
}
$("askForm").addEventListener("submit",async e=>{
  e.preventDefault();if(asking||busy)return;const question=$("question").value.trim();if(!question)return;
  asking=true;$("askBtn").disabled=$("indexBtn").disabled=$("demoBtn").disabled=true;
  message("You",question);$("question").value="";let pending=message("CodeTrailForgeAI",mode==="search"?"Searching source…":"Retrieving code and asking Claude…");
  try{
    if(mode==="search"){
      const hits=await api("/api/search?q="+encodeURIComponent(question));pending.querySelector(".bubble").textContent=hits.length?"Found "+hits.length+" relevant chunks. Expand a result to inspect the code.":"No matching code found. Try a class or method name.";addSources(pending,hits);
    }else{
      const r=await api("/api/ask",{method:"POST",body:JSON.stringify({question,agent:mode==="agent"})});const bubble=pending.querySelector(".bubble");
      if(r.warning)pending.append(node("div",r.warning,"notice"));
      const found=addSources(pending,r.sources);renderAnswer(bubble,r.answer,found);
    }
  }catch(e){pending.querySelector(".bubble").textContent=e.message;}
  finally{asking=false;$("askBtn").disabled=$("indexBtn").disabled=$("demoBtn").disabled=false;$("question").focus();pending.scrollIntoView({block:"nearest"});}
});
$("question").addEventListener("keydown",e=>{if((e.ctrlKey||e.metaKey)&&e.key==="Enter"){$("askForm").requestSubmit();}});
document.querySelectorAll("[data-tab]").forEach(b=>b.addEventListener("click",()=>{
  document.querySelectorAll("[data-tab]").forEach(x=>x.classList.toggle("active",x===b));for(const tab of ["chat","files","commits"])$(tab+"Panel").hidden=tab!==b.dataset.tab;
  if(b.dataset.tab==="files")loadFiles();if(b.dataset.tab==="commits")loadCommits();
}));
function renderFiles(){
  $("fileList").replaceChildren();const search=$("fileFilter").value.toLowerCase();
  paths.filter(p=>p.toLowerCase().includes(search)).forEach(path=>{const b=node("button",path);b.addEventListener("click",()=>loadFile(path));$("fileList").append(b);});
  if(!$("fileList").children.length)$("fileList").append(node("p","No matching indexed files.","muted"));
}
async function loadFiles(){try{paths=await api("/api/files");renderFiles();$("filePreview").replaceChildren(node("p","Select a file.","muted"));}catch(e){$("fileList").replaceChildren(node("p",e.message,"muted"));}}
async function loadFile(path){try{$("filePreview").replaceChildren(node("h3",path));const chunks=await api("/api/file?path="+encodeURIComponent(path));chunks.forEach(c=>{$("filePreview").append(node("small","Lines "+c.startLine+"–"+c.endLine,"muted"),node("pre",c.content));});}catch(e){$("filePreview").replaceChildren(node("p",e.message,"muted"));}}
async function loadCommits(){try{const c=await api("/api/commits");$("commitList").replaceChildren();c.forEach(commit=>{const d=node("div",undefined,"commit");d.append(node("code",commit.id),node("p",commit.subject),node("small",commit.date));$("commitList").append(d);});if(!c.length)$("commitList").append(node("p","No commits available. Index a local Git working tree to explore its history."));}catch(e){$("commitList").replaceChildren(node("p",e.message));}}
$("fileFilter").addEventListener("input",renderFiles);$("refreshFiles").addEventListener("click",loadFiles);$("refreshCommits").addEventListener("click",loadCommits);
api("/api/status").then(setStatus).catch(e=>notice(e.message,true));
let ai={provider:"Anthropic",model:"",configured:false};
function showAiNotice(){
  const n=$("aiNotice");n.hidden=mode==="search";
  n.textContent=ai.configured
    ?"External AI: in this mode, selected repository snippets (and tool results in Agent mode) are sent to "+ai.provider+" ("+ai.model+"). Do not use it on code you are not allowed to share. Search only stays local."
    :"AI modes are unavailable: ANTHROPIC_API_KEY is not set. Search only still works locally. If you set a key, selected snippets will be sent to "+ai.provider+" in AI modes.";
}
api("/api/ai").then(i=>{ai=i;}).catch(()=>{}).finally(showAiNotice);
api("/api/version").then(v=>{$("appVersion").textContent="v"+v.version;}).catch(()=>{$("appVersion").textContent="";});
