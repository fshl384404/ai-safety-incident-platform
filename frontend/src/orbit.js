const {cos,sin,PI}=Math, TAU=PI*2
const modes=[[.38,.3,.05],[1.78,.7,.28],[3.16,.46,-.18],[4.9,.13,.48]]

function ring(c,t,a,b,k,lift,distort){
 // Build the centre line and two rotating normal vectors once per frame.
 const segments=172,rows=[]
 for(let j=0;j<=segments;j++){
  const u=j*TAU/segments, v=2*u+t*.79+a
  const w=2*u+.6*sin(3*u+t)+t*.28+a*.6
  const r=190+24*cos(v)+20*sin(u*3-t*.71+a)
  const X=r*cos(u)+33*sin(v+t*.24)
  const Y=r*sin(u)*(.76+k*.18)+(34+b*29)*sin(v+.6)+29*cos(3*u-t*.39)
  const z=cos(w+lift)*80+24*sin(v)
  const ax=cos(u)*z+38*sin(w)
  const ay=sin(u)*z*.83+92*sin(w)
  rows.push([X,Y,ax,ay,22*sin(w*2),32*cos(w*2),sin(v),cos(v)])
 }
 // Ink density and a travelling glint give the filaments their depth.
 c.save()
 c.rotate(-.46+k*.38+lift*.15)
 c.scale(1.13+distort*.05,.805-distort*.12)
 const ink=c.createLinearGradient(-220,-160,230,140)
 ink.addColorStop(0,'#72bfff');ink.addColorStop(.24,'#2545ff')
 ink.addColorStop(.44,'#091bd1');ink.addColorStop(.67,'#4035ff')
 ink.addColorStop(.86,'#216bff');ink.addColorStop(1,'#78edff')
 function strand(i,wave=0){
  c.beginPath()
  const l=i*i-.28
  for(let j=0;j<=segments;j++){
   const p=rows[j],q=i+wave*p[6]
   const px=p[0]+p[2]*q+p[4]*l,py=p[1]+p[3]*q+p[5]*l
   if(j===0)c.moveTo(px,py);else c.lineTo(px,py)
  }
 }
 for(let j=0;j<=164;j++){
  const i=j/82-1
  const d=.5+.5*cos(i*8-t*.8)
  c.strokeStyle=ink
  c.globalAlpha=.32+.47*d;c.lineWidth=.57+.87*d
  strand(i);c.stroke()
 }
 for(let j=0;j<29;j++){
  const i=(j/14-1)*1.33
  c.strokeStyle=j%4?'#d4faff':'#ffffff'
  c.globalAlpha=.25+.49*cos(j+t*.9)**2;c.lineWidth=.78
  strand(i,.04*sin(t+j));c.stroke()
 }
 for(let j=0;j<22;j++){
  c.globalAlpha=.33-j*.011;c.strokeStyle='#456dff';c.lineWidth=.7
  strand((j%2?1:-1)*(1.03+j*.027),.08*cos(j+t));c.stroke()
 }
 for(let j=0;j<220;j++){
  const n=(j*31)%segments,p=rows[n],v=sin(j*321.65)*(1.26+.68*cos(t*.47+j))
  c.globalAlpha=.37+.55*cos(t+j)**2;c.fillStyle=j%3?'#2156ff':'white'
  const r=j%9?1.5:3.5
  c.fillRect(p[0]+p[2]*v+p[4]*v*v,p[1]+p[3]*v+p[5]*v*v,r,r)
 }
 c.restore()
}

// All event subscriptions are scoped to one mounted feature.
export function orbit(art,canvas,initial){
 const ctx=canvas.getContext('2d')
 const form=[...modes[initial]]
 let W,H,scale,raf=0,last=0,time=0,visible=true,turn=0,phase=0,entry=0
 let mx=0,my=0,x=0,y=0,scroll=0,hover=-1
 let labels=[],paused=true,index=initial
 function resize(){
  const ratio=Math.min(devicePixelRatio,1.6)
  W=art.clientWidth;H=art.clientHeight
  if(!W||!H)return
  canvas.width=W*ratio;canvas.height=H*ratio;scale=Math.min(W/800,H/540)
  ctx.setTransform(ratio,0,0,ratio,0,0)
  position()
 }
 function position(){
  labels=[...art.querySelectorAll('.point')]
  const slots=labels.length<=2?[[.31,.26],[.80,.713]]:[[.32,.19],[.72,.145],[.81,.605],[.46,.83],[.28,.6]]
  labels.forEach((p,i)=>{
   const [u,v]=slots[i]
   p.style.left=u*100+'%';p.style.top=v*100+'%'
   p.px=u*W;p.py=v*H
  })
  paint()
 }
 function paint(){
  ctx.clearRect(0,0,W,H)
  const cx=W*.562+x*29,cy=H*.51+y*25+scroll*H*.26
  ctx.save()
  ctx.translate(cx,cy)
  const mag=scale*.928*(1-scroll*.39)*(.65+.35*entry)
  ctx.scale(mag,mag)
  ctx.rotate((1-entry)*-.85+scroll*.8+turn)
  ctx.globalAlpha=entry
  ring(ctx,time+phase,form[0],form[1],form[2],y,x)
  ctx.restore()
  labels.forEach((p,i)=>{
   const u=p.px,v=p.py,dx=cx-u,dy=cy-v,l=Math.hypot(dx,dy)
   const f=1-145*mag/Math.max(l,1)
   const X=u+dx*f,Y=v+dy*f
   ctx.save()
   ctx.strokeStyle=hover===i?'#101932':'#284fff';ctx.lineWidth=hover===i?2:1
   ctx.beginPath();ctx.moveTo(u,v);ctx.lineTo(X,Y);ctx.stroke()
   ctx.beginPath();ctx.arc(X,Y,6,0,TAU);ctx.fillStyle='white';ctx.fill();ctx.stroke()
   ctx.beginPath();ctx.arc(X,Y,3,0,TAU);ctx.fillStyle='#284fff';ctx.fill()
   const pulse=(time*.72+i*.37)%1
   ctx.globalAlpha=1-pulse;ctx.beginPath();ctx.arc(X,Y,6+17*pulse,0,TAU);ctx.stroke()
   ctx.restore()
  })
 }
 function frame(now){
  const dt=Math.min(.055,(now-last)*.001)
  last=now
  const step=1-Math.exp(-dt*5.5)
   x+=(mx-x)*step;y+=(my-y)*step
   scroll+=(Math.min(1,scrollY/H)-scroll)*step
   entry+=(1-entry)*step
   time+=dt*(hover>=0 ? .12 : .45)
   turn*=1-step;phase*=1-step
   form.forEach((n,i)=>form[i]+=(modes[index][i]-n)*step)
  paint()
  raf=requestAnimationFrame(frame)
 }
 function sync(){
  cancelAnimationFrame(raf)
  if(!paused&&visible&&!document.hidden)raf=requestAnimationFrame(frame)
 }
 const observe=new IntersectionObserver(([record])=>{visible=record.isIntersecting;sync()})
 const sizes=new ResizeObserver(resize)
 observe.observe(art)
 sizes.observe(art)
 document.addEventListener('visibilitychange',sync)
 resize()
 return {
  pause(value){paused=value;if(paused){entry=1;paint()}sync()},
  change(n){
   index=n;hover=-1
   if(paused){form.splice(0,3,...modes[index]);turn=phase=0}
   else{turn=-.68;phase=1.5}
   position()
  },
  position,
  move(e){
   const rect=art.getBoundingClientRect()
   mx=2*(e.clientX-rect.left)/W-1;my=2*(e.clientY-rect.top)/H-1
   hover=labels.indexOf(e.target.closest('.point'))
  },
  leave(){mx=my=0;hover=-1},
  dispose(){
   cancelAnimationFrame(raf)
   document.removeEventListener('visibilitychange',sync)
   observe.disconnect();sizes.disconnect()
  }
 }
}
