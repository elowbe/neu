import com.neoloom.runtime.Res
import groovy.transform.Field
@Field Shader lens
@Field Texture photo
@Field Object shownImage

void setup(Gpu gpu){
  gpu.pipelinedReadback = true
  lens = gpu.shader(Res.text('res/canvas/scene/shaders/lens.frag'))
}

void render(Gpu gpu){
  def image = globals.get("input-image")
  if (image instanceof java.awt.image.BufferedImage && !image.is(shownImage)) {
    photo = gpu.texture(image)
    shownImage = image
  }
  lens.set("uHasImage", photo != null)
  if (photo != null) lens.set("uImage", photo)
  lens.set("uRadius", (globals.get("lens-radius") ?: 0.35) as float)
  lens.set("uStrength", (globals.get("lens-strength") ?: 0.6) as float)
  gpu.draw(lens)
}
