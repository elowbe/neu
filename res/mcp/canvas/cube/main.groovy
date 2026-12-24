import com.neoloom.runtime.Res
import groovy.transform.Field
@Field Shader lit

void setup(Gpu gpu){
  gpu.pipelinedReadback = true
  gpu.clearColor = [0.08, 0.09, 0.12]
  lit = gpu.shader(Res.text('res/canvas/scene/shaders/lit.vert'), Res.text('res/canvas/scene/shaders/lit.frag'))
}

void render(Gpu gpu){
  gpu.depthTest(true)
  gpu.cull(true)
  Mat4 model = Mat4.identity().rotateY(gpu.time).rotateX(gpu.time * 0.6)
  Mat4 view = Mat4.lookAt(0, 0, 3, 0, 0, 0, 0, 1, 0)
  lit.set("uMvp", gpu.perspective(45, 0.1, 100) * view * model)
  lit.set("uModel", model)
  lit.set("uColor", 0.2, 0.45, 1.0)
  gpu.draw(lit, gpu.cube())
}
