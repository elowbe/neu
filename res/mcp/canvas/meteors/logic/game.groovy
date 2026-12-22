@Field float px = 0, py = 0
@Field java.util.List<float[]> rocks = []
@Field float spawn = 0, score = 0
@Field boolean over = false
@Field Random rnd = new Random()


void tick(Float delta, input, int uiWidth, int uiHeight){
  if (over) {
    if (input.pressed('key:SPACE|south|start')) { rocks.clear(); score = 0; over = false }
    return
  }
  float speed = 260f * delta
  px += (float) (speed * input.axis('-key:LEFT|key:RIGHT|-dpadLeft|dpadRight|leftX|steering'))
  px = Math.max(12f, Math.min((float) uiWidth - 12f, px))
  spawn -= delta
  if (spawn <= 0) {
    spawn = Math.max(0.12f, 0.6f - score / 120f)
    rocks << ([rnd.nextFloat() * uiWidth, -20f, 8f + rnd.nextFloat() * 14f, 90f + rnd.nextFloat() * 120f + score * 2f] as float[])
  }
  for (float[] r : rocks) r[1] += r[3] * delta
  rocks.removeAll { it[1] > uiHeight + 30 }
  for (float[] r : rocks) if (Math.hypot(r[0] - px, r[1] - py) < r[2] + 10) over = true
  score += delta
}
