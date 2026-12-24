import com.neoloom.runtime.Res
import groovy.transform.Field
@Field Shader step, show, paint
@Field PingPong sim
@Field int cell = 4

void setup(Gpu gpu){
  gpu.pipelinedReadback = true
  sim = gpu.pingPong((int) (gpu.width / cell), (int) (gpu.height / cell))
  float[] seed = new float[sim.width * sim.height * 4]
  Random rnd = new Random()
  for (int i = 0; i < sim.width * sim.height; i++) { seed[i * 4] = rnd.nextFloat() < 0.25f ? 1f : 0f; seed[i * 4 + 3] = 1f }
  sim.read.texture.update(seed)
  step = gpu.shader(Res.text('res/canvas/scene/shaders/step.frag'))
  show = gpu.shader(Res.text('res/canvas/scene/shaders/show.frag'))
}

void render(Gpu gpu){
  step.set("uScreen", gpu.width, gpu.height)
  gpu.step(step, sim, "uState")
  show.set("uState", sim.read)
  gpu.draw(show)
}
