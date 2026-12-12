#!/usr/bin/env python3
"""Offscreen shader regression (Linux/EGL; needs numpy and moderngl).
Run from any directory: python tools/framegen_smoke.py
This exercises shader output, not Minecraft mixins, swaps, or frame rate.
"""
import os
import sys
from pathlib import Path
import numpy as np
import moderngl

os.environ.setdefault('MESA_SHADER_CACHE_DISABLE','true')
root=(Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent)/'src/main/resources/assets/livinghorizons_lux/shaders/core'
ctx=moderngl.create_standalone_context(backend='egl',require=330)
vs=(root/'fullscreen_quad.vsh').read_text()
buf=ctx.buffer(np.array([[-1,-1,0,0,0],[1,-1,0,1,0],[-1,1,0,0,1],[1,1,0,1,1]],dtype='f4').tobytes())
def shader(name):
    return ctx.program(vertex_shader=vs,fragment_shader=(root/(name+'.fsh')).read_text())
def tex(a, linear=True):
    t=ctx.texture((a.shape[1],a.shape[0]),a.shape[2],a.astype('f4').tobytes(),dtype='f4')
    t.repeat_x=t.repeat_y=False
    t.filter=(moderngl.LINEAR,moderngl.LINEAR) if linear else (moderngl.NEAREST,moderngl.NEAREST)
    return t
def draw(p, dims, samplers, values=None, dtype='f4'):
    t=ctx.texture(dims,4,dtype=dtype)
    t.repeat_x=t.repeat_y=False
    t.filter=(moderngl.NEAREST,moderngl.NEAREST)
    f=ctx.framebuffer([t])
    f.use()
    for i,(name, source) in enumerate(samplers.items()):
        p[name].value=i
        source.use(i)
    for name,value in (values or {}).items():
        if name not in p: continue
        if isinstance(value,np.ndarray):
            p[name].write(value.astype('f4').T.tobytes())
        else:
            p[name].value=value
    ctx.vertex_array(p,[(buf,'3f 2f','Position','UV0')]).render(mode=moderngl.TRIANGLE_STRIP)
    pixels=np.frombuffer(t.read(),dtype=dtype).astype('f4').reshape(dims[1],dims[0],4)
    assert np.isfinite(pixels).all()
    return t,pixels
w,h=128,96
src=np.random.default_rng(187).uniform(.1,.9,(h,w,4)).astype('f4'); src[:,:,3]=1
src_z=np.full((h,w,1),.6,np.float32)
depth=tex(src_z, False)
motion=shader('dual_fg_motion')
compose=shader('dual_fg_compose')
print('GL:',ctx.info['GL_RENDERER'])
print('motion uniforms',list(motion)); print('compose uniforms',list(compose))
delta=6
dst=np.roll(src,delta,axis=1)
finished=dst.copy(); finished[33:44,75:88,:3]=[.98,.02,.99]
ta=tex(src); tb=tex(dst); tfinished=tex(finished)
I=np.eye(4)
def flow(dir, mode, a_depth=depth, b_depth=depth):
    mat=np.eye(4)
    if mode: mat[0,3]=2*delta*dir/w
    return draw(motion,(w//4,h//4),{'FromColor':ta if dir>0 else tb,'ToColor':tb if dir>0 else ta,'FromDepth':a_depth,'ToDepth':b_depth},{'Mode':mode,'FromTo':mat,'FromToSky':I},dtype='f2')
core=(slice(18,-18),slice(19,70),slice(0,3))
for mode in (0,1):
    ab,af=flow(1,mode); ba,bf=flow(-1,mode)
    _,p=draw(compose,(w,h),{'OldWorld':ta,'NewWorld':tb,'NewFinished':tfinished,'FlowAB':ab,'FlowBA':ba,'OldDepth':depth,'NewDepth':depth})
    r=af[4:-4,5:-5,:]
    rr=bf[4:-4,5:-5,:]
    expected=np.roll(src,3,axis=1)
    mse=float(np.mean((p[core]-expected[core])**2))
    end=float(np.mean((dst[core]-expected[core])**2))
    print('mode',mode,'forward/reverse px',np.median(r[:,:,0])*w,np.median(rr[:,:,0])*w,'conf',np.mean(r[:,:,2]),'interpolation MSE',mse,'endpoint MSE',end)
    assert abs(np.median(r[:,:,0])*w - delta) < 0.6
    assert abs(np.median(rr[:,:,0])*w + delta) < 0.6
    assert mse < end * (.88 if mode==0 else .01)
    assert np.allclose(p[33:44,75:88,:3],finished[33:44,75:88,:3],atol=.001), 'HUD/hand mask mismatch'
occlusion=np.full_like(src_z,1)
_,dis=flow(1,1,depth,tex(occlusion,False))
assert float(np.max(dis[:,:,2])) < .001, 'reprojection accepted sky as terrain'
print('Synthetic translation, HUD/hand mask and geometric occlusion pass')
