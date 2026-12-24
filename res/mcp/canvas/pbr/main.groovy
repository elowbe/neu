// Physically based 3D with gpu.pbr(): metallic-roughness materials, a sun with soft shadows,
// sky lighting and reflections, a warm point light, see-through glass, a glowing emissive bar,
// clearcoat car paint and sheen velvet. Ambient occlusion, contact shadows and MSAA are on by
// default; light ground fog and a vignette add depth.
// Models: load once in setup with gpu.model(Res.file('res/models/thing.glb').path) and draw them
// inside pbr.render with pbr.draw(model, model.fitOnGround(1.5)); they keep their glTF materials.
// Real reflections: pbr.environment(Res.file('res/hdri/studio.hdr').path) for an .hdr panorama.
@Field Pbr pbr
@Field Light sun
@Field def spheres = []
@Field Material floor, hero, neon, panel

void setup(Gpu gpu){
    gpu.pipelinedReadback = true
    pbr = gpu.pbr()
    pbr.environment("sky")
    sun = pbr.sun()
    sun.angles(215, 38)
    pbr.pointLight([1.6, 0.5, 1.6], [1.0, 0.55, 0.25], 2.5)
    pbr.fog = 0.012                // haze per meter; fogHeight makes it hug the ground
    pbr.fogHeight = 3
    pbr.vignette = 0.25
    floor = gpu.material(color: [0.42, 0.44, 0.47], roughness: 0.85)
    hero = gpu.material(color: [1.0, 0.78, 0.34], metallic: 1, roughness: 0.22)
    neon = gpu.material(color: Color.BLACK, emissive: [0.2, 0.7, 1.0], emissiveStrength: 4, castShadows: false)
    // Prefer tessellation for relief. Replace this generated height map with a displacement texture when available.
    def flutes = gpu.art(128, 32) { g ->
        g.paint = new GradientPaint(0f, 0f, Color.BLACK, 16f, 0f, Color.WHITE, true)
        g.fillRect(0, 0, 128, 32)
    }
    panel = gpu.material(color: [0.68, 0.49, 0.24], metallic: 1, roughness: 0.34,
                         heightTexture: flutes, tessellation: 16, heightScale: 0.025)
    spheres = [
        gpu.material(color: [0.95, 0.95, 0.97], metallic: 1, roughness: 0.04),                // chrome
        gpu.material(color: [0.70, 0.03, 0.05], roughness: 0.45, clearcoat: 1),               // car paint
        gpu.material(color: [0.75, 0.90, 1.00], roughness: 0.05, opacity: 0.3),               // glass
        gpu.material(color: [0.10, 0.03, 0.22], roughness: 0.9, sheen: [0.75, 0.55, 1.0]),    // velvet
        gpu.material(color: [0.95, 0.64, 0.54], metallic: 1, roughness: 0.45)                 // brushed copper
    ]
}

void render(Gpu gpu){
    double yaw = gpu.time * 0.2
    pbr.lookAt(6 * Math.sin(yaw), 2.4, 6 * Math.cos(yaw), 0, 0.6, 0)
    pbr.render {
        pbr.draw(gpu.plane(), Mat4.scaling(400, 1, 400), floor)
        pbr.draw(gpu.cube(), Mat4.translation(0, 0.25, -0.6).scale(1.6, 0.5, 1.6), [color: [0.9, 0.9, 0.88], roughness: 0.6])
        // The quad faces +Z. Displacement in object units adds raised ribs to the pedestal.
        pbr.draw(gpu.quad(), Mat4.translation(0, 0.25, 0.201).scale(1.5, 0.4, 1), panel)
        pbr.draw(gpu.cube(), Mat4.translation(0, 1.05, -0.6).rotateY(gpu.time * 0.6).rotateX(0.6).rotateZ(0.6).scale(0.8), hero)
        pbr.draw(gpu.cube(), Mat4.translation(0, 0.04, -2.2).scale(4, 0.08, 0.08), neon)
        spheres.eachWithIndex { material, i ->
            pbr.draw(gpu.sphere(64), Mat4.translation(-2.4 + i * 1.2, 0.4, 1.4).scale(0.8), material)
        }
    }
}
