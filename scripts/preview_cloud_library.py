"""Render a standalone density inspector from a Caustica runtime JAR."""
import argparse
import base64
import gzip
from pathlib import Path
from zipfile import ZipFile

import numpy as np
from scipy.ndimage import distance_transform_edt


def inspect(jar):
    with ZipFile(jar) as archive:
        models = np.frombuffer(archive.read("caustica/rt/cloud_tower.rgba"), np.uint8).reshape(4,64,128,128,4)
        bounds = np.frombuffer(archive.read("caustica/rt/cloud_clearance.r8"), np.uint8).reshape(4,32,64,64)
    for i, model in enumerate(models):
        empty = (model[...,0] == 0) & (model[...,3] == 255)
        distance = distance_transform_edt(empty, sampling=(408/64, 10, 10))
        safe = np.maximum(distance-24, 0).reshape(32,2,64,2,64,2).min((1,3,5))
        if np.any(bounds[i] > safe):
            raise ValueError(f"Unsafe distance in cloud {i}")
        density = np.prod(model[..., [0,2,3]].astype(float)/255, axis=-1)
        print(f"{i}: occupied={np.mean(density > .1):.2%}, peak={density.max():.4f}, "
              f"maximum skip={bounds[i].max()} blocks")
        yield np.rint(density*255).astype(np.uint8)


PAGE = """<!doctype html><html lang="zh-CN"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Caustica 云形库</title>
<style>
*{box-sizing:border-box}body{margin:auto;padding:30px 20px;max-width:1050px;background:#0b1724;
color:#f1f7fc;font:15px/1.65 system-ui,"Microsoft YaHei",sans-serif}
h1{margin:3px 0 12px;font-size:30px}small{letter-spacing:.16em;color:#7fd7cc}
nav,section,header{display:flex;flex-wrap:wrap;gap:14px;align-items:center}
header{justify-content:space-between}nav{margin:12px 0 24px}
button{border:1px solid #425667;background:#15293c;color:inherit;border-radius:6px;padding:8px 18px;font:inherit;cursor:pointer}
button[aria-pressed=true]{background:#a6e3d8;color:#122838}
section{align-items:flex-start;gap:24px}article{flex:1.65;min-width:min(100%,370px)}
aside{flex:1;min-width:min(100%,260px)}canvas{width:100%;display:block;background:#183653;border-radius:6px}
article canvas{aspect-ratio:1280/408}aside canvas{aspect-ratio:1}
h2{font-size:16px;font-weight:500;margin:0 0 8px}h2 span,output{float:right;color:#e9bd82;font-size:14px}
input{width:100%;margin:13px 0 18px;accent-color:#80d7cc}
p{color:#aac1d2}footer{border-top:1px solid #334557;color:#a1b9ce;padding:16px 0;font-size:14px}
</style>
<header><div><small>CAUSTICA　/　05</small><h1>体素云形库</h1></div><button id="reset">回到中心剖面</button></header>
<nav id="choices" aria-label="选择体素模型"></nav>
<section><article><h2>东侧剖面　<span>东西偏移　<output id="ox"></output></span></h2>
<canvas id="east" width="640" height="204"></canvas><input aria-label="东西偏移" type="range" id="x" max="127" value="64">
<h2>南侧剖面　<span>南北偏移　<output id="oz"></output></span></h2>
<canvas id="south" width="640" height="204"></canvas><input aria-label="南北偏移" type="range" id="z" max="127" value="64">
</article><aside><h2>水平切片　<span>高度　<output id="oy"></output></span></h2>
<canvas id="plan" width="384" height="384"></canvas><input aria-label="切片高度" type="range" id="y" max="63" value="27">
<p id="detail">正在读取离线模型…</p></aside></section>
<footer>取自运行包中 128 × 128 × 64 的模型数据。浅色表示密度较高，虚线指向其他两个切片。
横向单位为格，高度相对低云底部。未加入实时侵蚀、周围程序云和光照。</footer>
<script>
const el=id=>document.getElementById(id);
const names=['原型云塔','层积云','积云塔','砧状风暴云'];
const descriptions=['原始轮廓，东西方向可穿行','低层气流沿宽底展开，形成多个相邻云区',
 '上升气流形成塔冠，保留东西向通道','强切变和高空外流形成宽阔云砧'];
const levels=[27,13,27,49];
function section(id,w,h,read,a,b){
 const canvas=el(id),ctx=canvas.getContext('2d'),temp=document.createElement('canvas');
 temp.width=w;temp.height=h;const g=temp.getContext('2d'),im=g.createImageData(w,h);
 for(let j=0;j<h;j++)for(let i=0;i<w;i++){
   const v=Math.sqrt(read(i,j)/255);
   im.data.set([19+222*v,49+198*v,79+176*v,255],4*(j*w+i));
 }
 g.putImageData(im,0,0);ctx.drawImage(temp,0,0,canvas.width,canvas.height);
 const x=(a+.5)*canvas.width/w,y=(b+.5)*canvas.height/h;
 ctx.strokeStyle='#f1c588';ctx.lineWidth=1.5;ctx.setLineDash([6,6]);ctx.beginPath();
 ctx.moveTo(x,0);ctx.lineTo(x,canvas.height);ctx.moveTo(0,y);ctx.lineTo(canvas.width,y);ctx.stroke();
}
async function start(){
 const raw=Uint8Array.from(atob('PAYLOAD'),c=>c.charCodeAt(0));
 const stream=new Blob([raw]).stream().pipeThrough(new DecompressionStream('gzip'));
 const data=new Uint8Array(await new Response(stream).arrayBuffer());
 let mode=2;
 function redraw(){
  const x=+el('x').value,z=+el('z').value,y=+el('y').value;
  const v=(i,j,k)=>data[((mode*64+k)*128+j)*128+i];
  el('ox').value=(x-63.5)*10;el('oz').value=(z-63.5)*10;el('oy').value=((y+.5)*408/64).toFixed(1);
  section('east',128,64,(i,j)=>v(x,127-i,63-j),127-z,63-y);
  section('south',128,64,(i,j)=>v(i,z,63-j),x,63-y);
  section('plan',128,128,(i,j)=>v(i,j,y),x,z);
  el('detail').textContent=descriptions[mode];
  document.querySelectorAll('nav button').forEach((b,i)=>b.setAttribute('aria-pressed',String(mode===i)));
 }
 function center(){el('x').value=64;el('z').value=64;el('y').value=levels[mode];redraw()}
 names.forEach((n,i)=>{const b=document.createElement('button');b.textContent=n;
   b.onclick=()=>{mode=i;center()};el('choices').appendChild(b)});
 el('reset').onclick=center;
 document.querySelectorAll('input').forEach(r=>r.oninput=redraw);center();
}
start().catch(()=>el('detail').textContent='请在支持 gzip 解压的现代浏览器中打开。');
</script></html>
"""


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    payload = b"".join(tile.tobytes() for tile in inspect(args.jar))
    encoded = base64.b64encode(gzip.compress(payload, mtime=0)).decode("ascii")
    args.output.write_text(PAGE.replace("PAYLOAD", encoded), encoding="utf-8")
