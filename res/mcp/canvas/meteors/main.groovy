import com.neoloom.runtime.Res
import groovy.transform.Field
@Field Shader sky, sprite
@Field Instances bodies
@Field def game = Res.script('res/canvas/scene/logic/game.groovy')
void setup(Gpu gpu){
  gpu.pipelinedReadback = true
  sky = gpu.shader(Res.text('res/canvas/scene/shaders/sky.frag'))
  sprite = gpu.shader(Res.text('res/canvas/scene/shaders/sprite.vert'), Res.text('res/canvas/scene/shaders/sprite.frag'))
  bodies = gpu.instances("body:3 color:3", [])
  game.px = uiWidth / 2f
  game.py = uiHeight - 40f
}

void tick(Float delta) { game.tick(delta, input, uiWidth, uiHeight) }

void render(Gpu gpu){
  gpu.draw(sky)
  def data = [game.px, game.py, 12f, 0.3f, 0.9f, 1f]
  for (float[] r : game.rocks) data.addAll([r[0], r[1], r[2], 0.75f, 0.45f, 0.3f])
  bodies.update(data)
  sprite.set("uProj", Mat4.ortho(0, gpu.width / gpu.resolutionScale, gpu.height / gpu.resolutionScale, 0, -1, 1))
  gpu.draw(sprite, gpu.quad(), bodies)
}

void draw(Graphics2D g){
  g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
  g.setColor(Color.WHITE)
  g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16))
  g.drawString("Score " + (int) game.score, 12, 24)
  if (game.over) g.drawString(input.activeDevice == 'keyboard' ? "Game over - press Space" : "Game over - press Start", (int) (uiWidth / 2 - 95), (int) (uiHeight / 2))
}
