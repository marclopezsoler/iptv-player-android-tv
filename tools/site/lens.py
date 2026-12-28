"""Makes the film on the character's glasses: docs/site/lens.mp4 and lens.webp. Needs numpy, Pillow and ffmpeg.
Run it in a folder with the three open films named in docs/CREDITS.txt, as bunny.mov, sintel.mp4 and spring.webm."""
import numpy as np, subprocess, sys, os
from PIL import Image, ImageFilter
hero=Image.open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../docs/site/hero.webp")).convert("RGBA"); a=np.asarray(hero).astype(float)/255
r,g,b=a[...,0],a[...,1],a[...,2]; H=1500
yy,xx=np.mgrid[0:H,0:H]
band=(yy>350)&(yy<900)
def clean(m,cx):
    im=Image.fromarray((m*255).astype("uint8")).filter(ImageFilter.MaxFilter(9)).filter(ImageFilter.MinFilter(9)).filter(ImageFilter.MinFilter(5)).filter(ImageFilter.MaxFilter(5)); return np.asarray(im)>127
red=clean((r>.6)&(r-g>.35)&band&(xx<750),0); blue=clean((b>.6)&(b-r>.3)&band&(xx>750),0)
box=lambda m:(xx[m].min(),yy[m].min(),xx[m].max()+1,yy[m].max()+1)
R,B=box(red),box(blue); X0,Y0,X1,Y1=min(R[0],B[0])-8,min(R[1],B[1])-8,max(R[2],B[2])+8,max(R[3],B[3])+8
print("red",R,"blue",B,"region",X0,Y0,X1,Y1)
W=960; S=W/(X1-X0); Ht=int(round((Y1-Y0)*S/2)*2)
mask=Image.fromarray(((red|blue)*255).astype("uint8")).crop((X0,Y0,X1,Y1)).filter(ImageFilter.MinFilter(3)).filter(ImageFilter.GaussianBlur(1.6))
m=Image.new("RGBA",mask.size,(255,255,255,0)); m.putalpha(mask); m.save("lens.webp",quality=90,lossless=False)
base=np.asarray(hero.convert("RGB").crop((X0,Y0,X1,Y1)).resize((W,Ht),Image.LANCZOS)).astype(np.float32)/255
print("css left %.3f%% top %.3f%% width %.3f%% ratio %d/%d"%(100*X0/H,100*Y0/H,100*(X1-X0)/H,W,Ht))
FPS,FADE=24,8
shots=[("bunny.mov",14.6,1.9,""),("sintel.mp4",30.4,2.3,"crop=1280:534,"),("spring.webm",376,2.6,""),("bunny.mov",24.6,1.9,""),("sintel.mp4",32.6,2.6,"crop=1280:534,"),("spring.webm",349,2.6,"")]
fw,fh=480,300
def load(f,t,d,c):
    c=c.replace("crop=1280:534","crop=iw:iw*534/1280")
    p=subprocess.run(["ffmpeg","-v","error","-ss",str(t),"-i",f,"-t",str(d),"-vf",f"{c}fps={FPS},scale={fw}:{fh}:force_original_aspect_ratio=increase,crop={fw}:{fh},hflip","-f","rawvideo","-pix_fmt","rgb24","-"],capture_output=True); assert p.returncode==0,p.stderr
    return np.frombuffer(p.stdout,np.uint8).reshape(-1,fh,fw,3).astype(np.float32)/255
clips=[load(*s) for s in shots]
seq=[]
for k,c in enumerate(clips):          # each clip fades into the next, the last one into the first
    n=clips[(k+1)%len(clips)]
    body=c[FADE:len(c)-FADE]; seq+=list(body)
    for i in range(FADE):
        t=(i+1)/(FADE+1); seq.append(c[len(c)-FADE+i]*(1-t)+n[i]*t)
print("frames",len(seq),"seconds %.1f"%(len(seq)/FPS))
enc=subprocess.Popen(["ffmpeg","-v","error","-y","-f","rawvideo","-pix_fmt","rgb24","-s",f"{W}x{Ht}","-r",str(FPS),"-i","-","-an","-vf","scale=out_color_matrix=bt709:out_range=tv","-c:v","libx264","-preset","slow","-crf","27","-pix_fmt","yuv420p","-colorspace","bt709","-color_primaries","bt709","-color_trc","bt709","-movflags","+faststart","-map_metadata","-1","lens.mp4"],stdin=subprocess.PIPE)
def put(out,film,bx,tint):
    x0,y0,x1,y1=[int(round(v)) for v in ((bx[0]-X0)*S-2,(bx[1]-Y0)*S-2,(bx[2]-X0)*S+2,(bx[3]-Y0)*S+2)]; x0=max(x0,0);y0=max(y0,0);x1=min(x1,W);y1=min(y1,Ht)
    w,h=x1-x0,y1-y0; k=max(w/fw,h/fh); im=Image.fromarray((film*255).astype("uint8")).resize((int(fw*k+1),int(fh*k+1)),Image.BILINEAR); l=(im.width-w)//2; t=(im.height-h)//2
    f=np.asarray(im.crop((l,t,l+w,t+h))).astype(np.float32)/255; L=(f@np.array([.2126,.7152,.0722],np.float32))[...,None]; L=np.clip((L-.04)*1.25,0,1)**.8
    out[y0:y1,x0:x1]=base[y0:y1,x0:x1]*(.16+.84*L)+.20*f*L
for i,film in enumerate(seq):
    o=base.copy(); put(o,film,R,0); put(o,film,B,0); o=(np.clip(o,0,1)*255).astype("uint8"); enc.stdin.write(o.tobytes())
enc.stdin.close(); enc.wait()
