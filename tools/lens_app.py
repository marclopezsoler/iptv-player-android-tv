# The character and its film for the app. Run: python3 tools/lens_app.py app/src/main/res/drawable-nodpi/lens.webp 55
import os, subprocess, sys, numpy as np
from PIL import Image
root=os.path.join(os.path.dirname(os.path.abspath(__file__)),"..","").replace("\\","/"); W,H=586,186; FPS=12
hero=Image.open(root+"docs/site/hero.webp").convert("RGBA")
base=np.asarray(hero.convert("RGB").crop((169,453,1331,822)).resize((W,H),Image.LANCZOS)).astype(np.float32)
mask=Image.open(root+"docs/site/lens.webp").convert("RGBA").getchannel("A").resize((W,H),Image.LANCZOS)
raw=subprocess.run(["ffmpeg","-v","error","-i",root+"docs/site/lens.mp4","-vf",f"fps={FPS},scale={W}:{H}:in_color_matrix=bt709","-f","rawvideo","-pix_fmt","rgb24","-"],capture_output=True,check=True).stdout
fr=np.frombuffer(raw,np.uint8).reshape(-1,H,W,3).astype(np.float32); out=[]
for f in fr:
    im=Image.fromarray((base*.55+f*.45).astype("uint8")).convert("RGBA"); im.putalpha(mask)
    black=Image.new("RGBA",im.size,(0,0,0,0)); out.append(Image.composite(im,black,mask.point(lambda v:255 if v else 0)))
out[0].save(sys.argv[1],save_all=True,append_images=out[1:],duration=round(1000/FPS),loop=0,quality=int(sys.argv[2]),method=4,minimize_size=False,kmax=60)
print(len(out),"frames")
hero.resize((800,800),Image.LANCZOS).save(root+"app/src/main/res/drawable-nodpi/ball.webp",quality=88,method=6)
