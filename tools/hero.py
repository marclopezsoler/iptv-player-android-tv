"""The large character on the website, with a surprised mouth. Renders tools/wow.png.
Run: blender -b --factory-startup -P tools/hero.py      then crop to its edges, 1500 pixels, docs/site/hero.webp"""
import math
import os

import bmesh
import bpy
from mathutils import Vector as V
from mathutils.bvhtree import BVHTree

SIZE, SAMPLES = 1800, 64
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene

def linear(h):
    v = [int(h[i:i + 2], 16) / 255 for i in (1, 3, 5)]
    return tuple(((c + .055) / 1.055) ** 2.4 if c > .04 else c / 12.92 for c in v) + (1,)

def material(colour, rough, coat=0):
    m = bpy.data.materials.new("m"); m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"].inputs
    b["Base Color"].default_value = linear(colour); b["Roughness"].default_value = rough; b["Coat Weight"].default_value = coat
    return m

def add(o, m):
    if o.name not in scene.collection.objects: scene.collection.objects.link(o)
    o.data.materials.append(m)
    for p in getattr(o.data, "polygons", []): p.use_smooth = True
    return o

def tube(points, radius, m, closed=False):
    c = bpy.data.curves.new("tube", "CURVE"); c.dimensions = "3D"; c.bevel_depth = radius; c.bevel_resolution = 8; c.use_fill_caps = True
    s = c.splines.new("NURBS"); s.points.add(len(points) - 1)
    for p, q in zip(s.points, points): p.co = (*q, 1)
    s.use_cyclic_u = closed; s.use_endpoint_u = not closed; s.order_u = 4; s.resolution_u = 16
    add(bpy.data.objects.new("tube", c), m)
    for q in (() if closed else (points[0], points[-1])):  # round ends
        bpy.ops.mesh.primitive_uv_sphere_add(radius=radius, location=q); add(bpy.context.object, m)

def lens(points, m):
    bm = bmesh.new()
    for q in points: bmesh.ops.translate(bm, verts=bmesh.ops.create_uvsphere(bm, u_segments=32, v_segments=20, radius=.028)["verts"], vec=q)
    h = bmesh.ops.convex_hull(bm, input=bm.verts)
    bmesh.ops.delete(bm, geom=[g for g in h["geom_interior"] if isinstance(g, bmesh.types.BMVert)], context="VERTS")
    me = bpy.data.meshes.new("lens"); bm.to_mesh(me); add(bpy.data.objects.new("lens", me), m)

# The ball and its fur
bpy.ops.mesh.primitive_uv_sphere_add(segments=64, ring_count=40, radius=1)
ball = add(bpy.context.object, material("#FCFAF9", .85))
ball.modifiers.new("fur", "PARTICLE_SYSTEM")
f = ball.particle_systems[0].settings
f.type = "HAIR"; f.count = 25600; f.hair_length = .023; f.hair_step = 3; f.use_advanced_hair = True
f.brownian_factor = .007; f.factor_random = .005; f.length_random = .45; f.tangent_factor = .003
f.root_radius = 1; f.tip_radius = .35; f.radius_scale = .003
f.child_type = "INTERPOLATED"; f.rendered_child_count = 10; f.child_length = 1; f.roughness_1 = .005; f.roughness_2 = .008; f.clump_factor = .05

# Glasses and smile
black = material("#0B0B0D", .28, .6)
z, y = .18, -1.06
for side, colour in ((-1, "#FF3B4E"), (1, "#22C7FF")):
    corners = [(-1, -.75), (-1, .75), (-.75, 1), (.75, 1), (1, .75), (1, -.75), (.75, -1), (-.75, -1)]
    rim = [(side * .40 + a * .315, y + abs(side * .40 + a * .315) * .12, z + b * .235) for a, b in corners]
    lens([(q[0] * .97 + side * .01, q[1], q[2] * .99) for q in rim], material(colour, .08, 1)); tube(rim, .052, black, True)
    tube([(side * .70, y + .10, z + .05), (side * .90, -.58, z + .05), (side * 1.0, -.12, z + .02)], .035, black)
tube([(-.085, y + .01, z + .03), (0, y - .02, z + .055), (.085, y + .01, z + .03)], .04, black)
surface = BVHTree.FromObject(ball, bpy.context.evaluated_depsgraph_get())
def on_ball(x, zz, out): return surface.ray_cast(V((x, -6, zz)), V((0, 1, 0)))[0] + V((0, -out, 0))
def patch(cx, cz, rx, rz, out, m, inside=None):
    """A filled oval lying on the ball, bulging a little."""
    bm = bmesh.new(); rings, n = 10, 48; rows = [[bm.verts.new(on_ball(cx, cz, out))]]
    for k in range(1, rings + 1):
        row = []
        for a in range(n):
            t = a / n * 2 * math.pi; x, zz = cx + rx * k / rings * math.cos(t), cz + rz * k / rings * math.sin(t)
            if inside:  # stay within the mouth
                ox, oz, orx, orz = inside; d = math.hypot((x - ox) / orx, (zz - oz) / orz)
                if d > 1: x, zz = ox + (x - ox) / d, oz + (zz - oz) / d
            row.append(bm.verts.new(on_ball(x, zz, out - .012 * (k / rings) ** 3)))
        rows.append(row)
    for a in range(n): bm.faces.new((rows[0][0], rows[1][a], rows[1][(a + 1) % n]))
    for k in range(1, rings):
        for a in range(n): bm.faces.new((rows[k][a], rows[k + 1][a], rows[k + 1][(a + 1) % n], rows[k][(a + 1) % n]))
    me = bpy.data.meshes.new("patch"); bm.to_mesh(me); add(bpy.data.objects.new("patch", me), m)
MX, MZ, RX, RZ = 0, -.445, .118, .15
patch(MX, MZ, RX, RZ, .046, material("#2A0A10", .6))
patch(MX, MZ - .10, .085, .075, .058, material("#E8596C", .45, .3), (MX, MZ, RX * .93, RZ * .93))
tube([on_ball(MX + RX * math.cos(a / 16 * 2 * math.pi), MZ + RZ * math.sin(a / 16 * 2 * math.pi), .06) for a in range(16)], .032, black, True)

def look_at(o, place):
    o.location = place; o.rotation_euler = (-V(place)).to_track_quat("-Z", "Y").to_euler(); scene.collection.objects.link(o)

for place, watts, size, colour in (((-2.8, -4.2, 4.2), 430, 2.6, "#FFF4E8"), ((3.6, -3.2, .6), 110, 3, "#DCE6FF"), ((1.5, 3.2, 3.4), 420, 2.4, "#FFFFFF"), ((-3.4, 2.4, -.6), 160, 2, "#FFD9F0")):
    l = bpy.data.lights.new("light", "AREA"); l.energy = watts; l.size = size; l.color = linear(colour)[:3]; look_at(bpy.data.objects.new("light", l), place)
scene.world = bpy.data.worlds.new("world"); scene.world.use_nodes = True
sky = scene.world.node_tree.nodes["Background"].inputs; sky[0].default_value = (.95, .95, 1, 1); sky[1].default_value = .8
camera = bpy.data.cameras.new("camera"); camera.lens = 130; scene.camera = bpy.data.objects.new("camera", camera); look_at(scene.camera, (0, -8.6, .55))

r = scene.render; r.engine = "CYCLES"; r.film_transparent = True; r.resolution_x = r.resolution_y = SIZE; r.image_settings.color_mode = "RGBA"
r.use_stamp = False; r.filepath = os.path.join(os.path.dirname(os.path.abspath(__file__)), "wow.png")
scene.cycles.samples = SAMPLES; scene.view_settings.view_transform = "Standard"; scene.view_settings.exposure = -.62
if bpy.app.build_platform == b"Darwin":
    p = bpy.context.preferences.addons["cycles"].preferences; p.compute_device_type = "METAL"; p.get_devices()
    for d in p.devices: d.use = True
    scene.cycles.device = "GPU"
bpy.ops.render.render(write_still=True)
