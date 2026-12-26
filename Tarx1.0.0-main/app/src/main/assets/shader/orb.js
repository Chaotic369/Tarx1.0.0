window.ORB_GLSL=`
vec4 orb(vec2 p,float t,float lv,float hi){
  float R=0.62*(1.0+lv*0.13);
  float d=length(p)/R;
  float aa=1.0-smoothstep(0.985,1.015,d);
  vec3 n=vec3(p/R,sqrt(max(0.0,1.0-d*d)));
  vec3 col=vec3(0.005,0.015,0.07);
  for(int i=0;i<5;i++){
    float k=float(i);
    float a=t*(0.35+0.09*k)+k*1.7;
    float b=t*(0.23+0.05*k)+k*2.9;
    vec3 ax=vec3(cos(a)*cos(b),sin(b),sin(a)*cos(b));
    float w=dot(n,ax)+(0.14+lv*0.26)*sin(3.0*n.x+2.0*n.y+t*1.3+k)
      +hi*0.055*sin(13.0*n.x-9.0*n.y+t*5.0+k*2.0);
    float line=exp(-abs(w)*38.0)+0.22*exp(-abs(w)*7.0);
    float lit=0.25+0.75*pow(0.5+0.5*sin(dot(n.xy,vec2(cos(b),sin(a)))*2.5+t+k),2.0);
    col+=mix(vec3(0.05,0.3,1.0),vec3(0.55,0.85,1.0),lit*lit)*line*lit*0.6;
  }
  col+=vec3(0.08,0.42,1.0)*pow(min(d,1.0),7.0)*(0.75+lv*0.5);
  col*=aa;
  float glow=exp(-max(d-1.0,0.0)*5.0)*(1.0-aa)*(0.34+lv*0.3)*(1.0-smoothstep(0.75,1.0,length(p)));
  col=min(col+vec3(0.02,0.25,0.85)*glow,vec3(1.0));
  float al=max(max(aa*0.9,glow),max(col.r,max(col.g,col.b)));
  return vec4(col,al);
}
`;
