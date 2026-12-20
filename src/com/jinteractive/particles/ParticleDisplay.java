package com.jinteractive.particles;

import java.awt.Graphics2D;
import java.util.ArrayList;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class ParticleDisplay extends Display {
	private ArrayList<ParticleSystem> particleSystems;
	private boolean useGlobalScale = true;
	private float deltaTime = 0.016f; // Default to ~60 FPS
	
	public ParticleDisplay(GraphicsPanel panel, Camera camera, Box bounds) {
		super(panel, camera, bounds);
		this.particleSystems = new ArrayList<ParticleSystem>();
		this.focusable = false; // Particles typically don't need focus
		this.movable = false; // Particles typically don't need to be moved by user
	}
	
	public ParticleDisplay(GraphicsPanel panel, Camera camera, Vector2D position, Vector2D size) {
		this(panel, camera, new Box(position, size));
	}
	
	public ParticleDisplay(GraphicsPanel panel, Camera camera, Vector2D position) {
		this(panel, camera, new Box(position, new Vector2D(400, 400))); // Default size
	}

	@Override
	public void draw(Graphics2D g2d) {
		Vector2D cameraOffset = useGlobalScale ? getCamera().mult(-1) : new Vector2D(0, 0);
		
		// Update scale for all particle systems based on camera zoom
		if (useGlobalScale) {
			float scale = getCamera().zoom;
			for (ParticleSystem system : particleSystems) {
				system.scale = scale;
			}
		}
		
		// Draw all particle systems
		for (ParticleSystem system : particleSystems) {
			system.draw(g2d, cameraOffset);
		}
	}

	@Override
	public void think(Float delta) {
		if (delta != null) {
			this.deltaTime = delta;
		}
		
		// Update all particle systems
		for (int i = particleSystems.size() - 1; i >= 0; i--) {
			ParticleSystem system = particleSystems.get(i);
			system.update(deltaTime);
			
			// Remove dead particle systems
			if (system.isDead()) {
				particleSystems.remove(i);
			}
		}
	}

	@Override
	public void onFocus() {
		// Particles typically don't need focus behavior
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		// Override in subclasses if needed
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// Override in subclasses if needed
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// Override in subclasses if needed
	}
	
	// Particle system management methods
	
	public void addParticleSystem(ParticleSystem system) {
		particleSystems.add(system);
	}
	
	public void removeParticleSystem(ParticleSystem system) {
		particleSystems.remove(system);
	}
	
	public void clearParticleSystems() {
		particleSystems.clear();
	}
	
	public ArrayList<ParticleSystem> getParticleSystems() {
		return new ArrayList<ParticleSystem>(particleSystems);
	}
	
	public int getParticleSystemCount() {
		return particleSystems.size();
	}
	
	public int getTotalParticleCount() {
		int total = 0;
		for (ParticleSystem system : particleSystems) {
			total += system.getParticleCount();
		}
		return total;
	}
	
	// Convenience methods for creating common particle effects
	
	public ExplosionParticleSystem createExplosion(Vector2D position) {
		ExplosionParticleSystem explosion = new ExplosionParticleSystem(position);
		addParticleSystem(explosion);
		return explosion;
	}
	
	public ExplosionParticleSystem createExplosion(float x, float y) {
		return createExplosion(new Vector2D(x, y));
	}
	
	public HitParticleSystem createHit(Vector2D position) {
		HitParticleSystem hit = new HitParticleSystem(position);
		addParticleSystem(hit);
		return hit;
	}
	
	public HitParticleSystem createHit(float x, float y) {
		return createHit(new Vector2D(x, y));
	}
	
	public TorchParticleSystem createTorch(Vector2D position) {
		TorchParticleSystem torch = new TorchParticleSystem(position);
		addParticleSystem(torch);
		return torch;
	}
	
	public TorchParticleSystem createTorch(float x, float y) {
		return createTorch(new Vector2D(x, y));
	}
	
	public BurnParticleSystem createBurn(Vector2D position) {
		BurnParticleSystem burn = new BurnParticleSystem(position);
		addParticleSystem(burn);
		return burn;
	}
	
	public BurnParticleSystem createBurn(float x, float y) {
		return createBurn(new Vector2D(x, y));
	}
	
	public HealParticleSystem createHeal(Vector2D position) {
		HealParticleSystem heal = new HealParticleSystem(position);
		addParticleSystem(heal);
		return heal;
	}
	
	public HealParticleSystem createHeal(float x, float y) {
		return createHeal(new Vector2D(x, y));
	}
	
	public BloodParticleSystem createBlood(Vector2D position) {
		BloodParticleSystem blood = new BloodParticleSystem(position);
		addParticleSystem(blood);
		return blood;
	}
	
	public BloodParticleSystem createBlood(float x, float y) {
		return createBlood(new Vector2D(x, y));
	}
	
	public SpeedParticleSystem createSpeed(Vector2D position) {
		SpeedParticleSystem speed = new SpeedParticleSystem(position);
		addParticleSystem(speed);
		return speed;
	}
	
	public SpeedParticleSystem createSpeed(float x, float y) {
		return createSpeed(new Vector2D(x, y));
	}
	
	public LightningParticleSystem createLightning(Vector2D position) {
		LightningParticleSystem lightning = new LightningParticleSystem(position);
		addParticleSystem(lightning);
		return lightning;
	}
	
	public LightningParticleSystem createLightning(float x, float y) {
		return createLightning(new Vector2D(x, y));
	}
	
	public ArrowTrailParticleSystem createArrowTrail(Vector2D position) {
		ArrowTrailParticleSystem trail = new ArrowTrailParticleSystem(position);
		addParticleSystem(trail);
		return trail;
	}
	
	public ArrowTrailParticleSystem createArrowTrail(float x, float y) {
		return createArrowTrail(new Vector2D(x, y));
	}
	
	public FireTrailParticleSystem createFireTrail(Vector2D position) {
		FireTrailParticleSystem trail = new FireTrailParticleSystem(position);
		addParticleSystem(trail);
		return trail;
	}
	
	public FireTrailParticleSystem createFireTrail(float x, float y) {
		return createFireTrail(new Vector2D(x, y));
	}
	
	public IceExplosionParticleSystem createIceExplosion(Vector2D position) {
		IceExplosionParticleSystem ice = new IceExplosionParticleSystem(position);
		addParticleSystem(ice);
		return ice;
	}
	
	public IceExplosionParticleSystem createIceExplosion(float x, float y) {
		return createIceExplosion(new Vector2D(x, y));
	}
	
	public TinyHitParticleSystem createTinyHit(Vector2D position) {
		TinyHitParticleSystem hit = new TinyHitParticleSystem(position);
		addParticleSystem(hit);
		return hit;
	}
	
	public TinyHitParticleSystem createTinyHit(float x, float y) {
		return createTinyHit(new Vector2D(x, y));
	}
	
	public SpellShotTrailParticleSystem createSpellShotTrail(Vector2D position) {
		SpellShotTrailParticleSystem trail = new SpellShotTrailParticleSystem(position);
		addParticleSystem(trail);
		return trail;
	}
	
	public SpellShotTrailParticleSystem createSpellShotTrail(float x, float y) {
		return createSpellShotTrail(new Vector2D(x, y));
	}
	
	// Settings
	
	public boolean isUsingGlobalScale() {
		return useGlobalScale;
	}
	
	public void setUseGlobalScale(boolean useGlobalScale) {
		this.useGlobalScale = useGlobalScale;
	}
	
	public float getDeltaTime() {
		return deltaTime;
	}
	
	public void setDeltaTime(float deltaTime) {
		this.deltaTime = deltaTime;
	}
} 