/* Home orb: a particle vortex. Dots are born at the rim of the hole and flow outward on a slow spiral; voices and music
   send ripples out through them and beats throw shock rings. Black dots in light mode, white in dark. Drawn with WebGL.
   The floating orb (executor/OrbView.kt) uses the same motion. */
(()=>{
const home=document.getElementById('orb'),homeCv=document.getElementById('orbcv'),ph=document.getElementById('ph');
if(!home||!homeCv)return;
const SPOKES=144,RINGS=34,DUST=700,HIST=32,SCALE=1.6,TAU=Math.PI*2;   // the canvas is larger than the button, so beats can spill out
const clamp=v=>v<0?0:v>1?1:v;
const read=fn=>{try{return window.TarxNative&&TarxNative[fn]?+TarxNative[fn]()||0:0}catch(e){return 0}};

/* every dot: angle (turns), place in the flow (0..1), kind (0 = stream, otherwise a loose mote) */
const N=SPOKES*RINGS+DUST,DOTS=new Float32Array(N*3);
let n=0;
for(let j=0;j<RINGS;j++)for(let i=0;i<SPOKES;i++){DOTS[n++]=(i+(j%2)*.5)/SPOKES;DOTS[n++]=j/RINGS;DOTS[n++]=0}
let seed=7;const rnd=()=>(seed=seed*16807%2147483647)/2147483647;
for(let i=0;i<DUST;i++){DOTS[n++]=rnd();DOTS[n++]=rnd();DOTS[n++]=.05+rnd()}

const VS=`attribute vec3 a;
uniform float R,half_,flow,spin,level,hit,detail,breath,hf,bp,sw,h[${HIST}];
uniform vec3 p;uniform vec2 w[4];
varying float al,soft;
void main(){
  float z=fract(a.y+flow*(a.z>0.?1.+floor(a.z*3.):1.));
  float ang=a.x*${TAU}+spin*.4+sw*(.3+z*.7)+z*.5+(a.z>0.?sin(p.x+a.z*40.)*.06:0.);
  /* loudness travels outward: a dot further out shows what was heard a moment ago */
  float x=clamp(z*29.-hf,0.,${HIST-2}.);int i=int(x);
  float e=mix(h[i],h[i+1],fract(x));
  float s=a.x*${TAU}+spin*.35;
  float wave=(sin(s*3.+p.x+z*3.)+sin(s*5.-p.y+z*6.)+sin(s*8.+p.z-z*9.))/3.;
  float fine=sin(s*19.+p.y*3.-z*22.)*detail;
  float lift=0.;
  for(int k=0;k<4;k++)lift=max(lift,w[k].y*max(0.,1.-abs(z-w[k].x)*7.));
  float hole=.50+breath+level*.09+hit*.06;
  float d=hole+pow(z,1.35)*(.82+e*.22);
  d+=sin(z*7.-bp)*(.02+level*.03)*(.6+z)+hit*.04*(1.-z);
  d+=(wave*(.042+e*.26)+fine*.035)*smoothstep(0.,.45,z+.12)+lift*.075;
  if(a.z>0.)d+=(fract(a.z*13.7)-.5)*.16;
  gl_Position=vec4(vec2(cos(ang),-sin(ang))*d*R/half_,0.,1.);
  float size=R*(.010+.030*pow(z,1.3))*(1.+e*.35+lift*.7+level*.15);
  if(a.z>0.)size*=.5+fract(a.z*7.3)*.9;
  gl_PointSize=max(1.,size);
  al=smoothstep(0.,.07,z)*(1.-smoothstep(.62,1.,z))*(1.-smoothstep(1.28,1.56,d));
  al*=clamp(.62+.3*(1.-z)+max(0.,wave)*(.25+e)+e*.3+lift*.6,0.,1.);
  if(a.z>0.)al*=.5;
  soft=z;
}`;
const FS=`precision mediump float;uniform vec3 col;varying float al,soft;
void main(){float q=length(gl_PointCoord-.5);float v=al*(1.-smoothstep(mix(.30,.08,soft),.5,q));gl_FragColor=vec4(col*v,v);}`;

const made=new WeakMap();
function setup(cv){
  const gl=cv.getContext('webgl',{alpha:true,premultipliedAlpha:true,antialias:false});
  if(!gl)return null;
  const prog=gl.createProgram();
  for(const[type,src]of[[gl.VERTEX_SHADER,VS],[gl.FRAGMENT_SHADER,FS]]){const s=gl.createShader(type);gl.shaderSource(s,src);gl.compileShader(s);gl.attachShader(prog,s)}
  gl.linkProgram(prog);
  if(!gl.getProgramParameter(prog,gl.LINK_STATUS)){console.warn('orb',gl.getProgramInfoLog(prog));return null}
  gl.useProgram(prog);
  gl.bindBuffer(gl.ARRAY_BUFFER,gl.createBuffer());gl.bufferData(gl.ARRAY_BUFFER,DOTS,gl.STATIC_DRAW);
  const at=gl.getAttribLocation(prog,'a');gl.enableVertexAttribArray(at);gl.vertexAttribPointer(at,3,gl.FLOAT,false,0,0);
  gl.enable(gl.BLEND);gl.blendFunc(gl.ONE,gl.ONE_MINUS_SRC_ALPHA);
  const u={};['R','half_','flow','spin','level','hit','detail','breath','hf','bp','sw','h','p','w','col'].forEach(k=>u[k]=gl.getUniformLocation(prog,k));
  cv.addEventListener('webglcontextlost',e=>{e.preventDefault();made.set(cv,{lost:1})});
  cv.addEventListener('webglcontextrestored',()=>made.delete(cv));
  return{gl,u};
}

let bp=0,level=0,vel=0,hit=0,kickWas=0,slow=0,detail=0,sharp=0,spin=0,flow=0,hf=0,last=0,polled=0,target=0,waves=[];
const p=new Float32Array(3),hist=new Float32Array(HIST),wv=new Float32Array(8);

function hear(now){
  if(now-polled<33)return;
  polled=now;
  /* native level is a 0..1 power; square root lifts quiet sound, the gain makes loud sound look loud */
  const y=clamp(Math.sqrt(read('audioLevel'))*1.9);
  const kick=read('audioKick');
  sharp=read('audioDetail');
  const beat=Math.max(kick>.15?kick:0,clamp((y-slow-.12)*2.2));
  if(beat>.2&&beat>kickWas+.08){hit=Math.max(hit,beat);if(waves.length<4)waves.push({r:0,s:beat})}
  kickWas=beat;slow+=(y-slow)*.18;target=y;
}
function draw(now){
  requestAnimationFrame(draw);
  const tu=document.querySelector('#tu .tu-orbcv');   // the tutorial shows this same orb
  const cv=tu||homeCv,orb=tu?tu.parentElement:home;
  if(document.hidden||!orb.offsetParent){last=now;return}
  const dt=Math.min(.05,(now-last)/1000||.016);last=now;
  hear(now);
  const state=ph.dataset.orb||'idle';
  let want=target;
  if(want<.02&&state==='thinking')want=.18+.12*Math.sin(now/160);
  if(want<.02&&state==='connecting')want=.1+.08*Math.sin(now/260);
  /* a spring, slightly under-damped: jumps with the sound, overshoots a little, settles without jitter */
  vel+=((want-level)*(want>level?260:90)-vel*(want>level?23:15))*dt;level=clamp(level+vel*dt);
  hit*=Math.exp(-dt*5);
  detail+=(sharp-detail)*(1-Math.exp(-dt*12));
  /* phases are added up, never time × level, so a change in loudness can not make the dots jump */
  spin=(spin+dt*(.07+level*.28+(state==='thinking'?.9:0)))%(TAU*20);
  flow=(flow+dt*(.045+level*.13+hit*.08+(state==='thinking'?.08:0)))%1;
  bp=(bp+dt*(1.1+level*2.2))%(TAU*50);
  const q=dt*(1.1+level*6);p[0]=(p[0]+q)%TAU;p[1]=(p[1]+q*1.3)%TAU;p[2]=(p[2]+q*.7)%TAU;
  hf+=dt*30;while(hf>=1){hf-=1;hist.copyWithin(1,0);hist[0]=level}
  waves.forEach(w=>w.r+=dt*1.5);waves=waves.filter(w=>w.r<1.15);

  let m=made.get(cv);
  if(m===undefined){m=setup(cv);made.set(cv,m)}
  if(!m||m.lost)return;
  const css=orb.clientWidth*SCALE,dpr=Math.min(3,window.devicePixelRatio||1),px=Math.round(css*dpr);
  if(cv.width!==px){cv.width=cv.height=px;cv.style.width=cv.style.height=css+'px'}
  const{gl,u}=m;
  gl.viewport(0,0,px,px);gl.clearColor(0,0,0,0);gl.clear(gl.COLOR_BUFFER_BIT);
  wv.fill(0);waves.forEach((w,i)=>{wv[i*2]=w.r;wv[i*2+1]=w.s});
  const c=document.documentElement.dataset.theme==='light'?0:1;
  gl.uniform1f(u.R,orb.clientWidth*dpr/2);gl.uniform1f(u.half_,px/2);
  gl.uniform1f(u.flow,flow);gl.uniform1f(u.spin,spin);gl.uniform1f(u.level,level);gl.uniform1f(u.hit,hit);
  gl.uniform1f(u.detail,detail);gl.uniform1f(u.breath,Math.sin(now/900)*.016);gl.uniform1f(u.hf,hf);gl.uniform1f(u.bp,bp);gl.uniform1f(u.sw,Math.sin(bp*.4)*.55);
  gl.uniform1fv(u.h,hist);gl.uniform3fv(u.p,p);gl.uniform2fv(u.w,wv);gl.uniform3f(u.col,c,c,c);
  gl.drawArrays(gl.POINTS,0,N);
}
requestAnimationFrame(draw);
})();
