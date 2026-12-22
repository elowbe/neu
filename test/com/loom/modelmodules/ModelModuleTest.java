package com.loom.modelmodules;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import com.loom.graph.Graph;
import com.loom.graph.nodes.*;
import com.loom.localmodels.LocalModelManager;
import com.neoloom.main.GraphRuntimeJarBuilder;

class ModelModuleTest {
	@TempDir Path root;

	@Test void portable() throws Exception {
		ModelPackage pack = new ModelPackage(ModelModules.example());
		List<String> names = ModelModules.publish(pack,root);
		assertEquals(List.of("ai/linear/classify","ai/linear/prepare","ai/linear/load"),names);
		for (String name : names) {
			Path copy = Files.copy(root.resolve(name + ".neu"),root.resolve(Path.of(name).getFileName()+".neu"));
			assertEquals(pack.digest,ModelPackage.read(copy).digest);
			ModuleNode node = new ModuleNode(new Graph(),new JSONObject(Files.readString(copy)));
			assertEquals("auto",node.getAttribute("device").getValue());
			assertEquals(String.class,node.getAttribute("model-ref").getType());
			assertTrue(node.getModuleGraph().getNodeList().stream().anyMatch(ModelTaskNode.class::isInstance));
		}
		assertFalse(Files.exists(root.resolve("res")));
		assertNotEquals(names,ModelModules.publish(pack,root));
		assertThrows(FileAlreadyExistsException.class,() -> ModelModules.publish(pack,root));
	}

	@Test void invalidPackages() {
		JSONObject doc = ModelModules.example();
		doc.getJSONArray("outputs").getJSONObject(0).put("name","error");
		assertThrows(IllegalArgumentException.class,() -> new ModelPackage(doc));
		JSONObject bad = ModelModules.example();
		bad.getJSONObject("variants").getJSONArray("small").getJSONObject(0).put("path","../outside");
		assertThrows(IllegalArgumentException.class,() -> new ModelPackage(bad));
		ModelPackage pack = new ModelPackage(ModelModules.example());
		assertThrows(IllegalArgumentException.class, () -> pack.devices("cuda"));
		assertThrows(IllegalStateException.class, () -> ModelReview.check(pack,"small","untrusted"));
	}

	private static String approve(ModelPackage pack) {
		String plan = "small • [cpu] • " + System.getProperty("neu.python", System.getProperty("os.name").startsWith("Win") ? "python" : "python3") + " • Model Storage";
		String key = ModelPackage.hash(pack.digest + "\n" + plan);
		System.setProperty("neu.model.approve",key);
		return key;
	}

	@AfterEach void cleanup() { System.clearProperty("neu.model.approve"); }

	@Tag("external") @Test @Timeout(60) void inference() throws Exception {
		ModelPackage pack = new ModelPackage(ModelModules.example());
		String key = approve(pack);
		var sample = new JSONObject().put("keep-loaded",true);
		var expected = new JSONObject().put("label","positive").put("score",1.0);
		var result = ModelModules.test(pack,sample,expected,()->false,System.out::println);
		String ref = result.get("model-ref").toString();
		assertTrue(ref.startsWith("neu:model-modules/"));
		Graph parent = new Graph();
		ModuleNode node = new ModuleNode(parent,pack.graph("infer"));
		node.properties.put("quick_x",-1);
		parent.execute();
		assertEquals("negative",node.getAttribute("label").getValue(), String.valueOf(node.getAttribute("error").getValue()));
		assertEquals(ref,node.getAttribute("model-ref").getValue());
		assertFalse(LocalModelManager.get().unload(ref).unloaded().isEmpty());
		System.setProperty("neu.model.offline","true");
		try {
			var cold = ModelRuntime.execute(pack,"prepare",Map.of(),()->false,s->{});
			assertEquals(0.0,cold.get("downloaded-bytes"));
			assertEquals("positive",ModelRuntime.execute(pack,"infer",Map.of(),()->false,s->{}).get("label"));
		} finally { System.clearProperty("neu.model.offline"); }
		new ConsoleNode(parent).getAttribute("input").connect(node.getAttribute("label"));
		Path jar = root.resolve("export.jar");
		GraphRuntimeJarBuilder.build(parent.toJSON().toString(),jar);
		Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
				"-Djava.awt.headless=true","-Dapp.dir=" + root.resolve("clean"),"-Dneu.model.approve=" + key,
				"-jar",jar.toString()).directory(root.toFile()).redirectErrorStream(true).start();
		try {
			assertTrue(child.waitFor(30,TimeUnit.SECONDS));
			String log = new String(child.getInputStream().readAllBytes());
			assertTrue(log.contains("negative"),log);
		} finally { child.destroyForcibly(); }
	}
	@Tag("external") @Test @Timeout(45) void preparePrewarmCancelAndRecover() throws Exception {
		var doc = ModelModules.example();
		doc.put("adapter",doc.getString("adapter").replace("    score =", """
				    import os, time
				    if inputs['x'] == 13: os._exit(1)
				    if inputs['x'] == 14:
				        ctx['progress']('entered')
				        time.sleep(20)
				    score =\
				"""));
		var pack = new ModelPackage(doc);
		approve(pack);
		var setup = ModelRuntime.execute(pack,"prepare",Map.of(),()->false,s->{});
		assertTrue(Files.isRegularFile(Path.of(setup.get("model-folder").toString(),"model/weights.json")));
		String ref = setup.get("model-ref").toString();
		assertEquals(ref,ModelRuntime.execute(pack,"load",Map.of(),()->false,s->{}).get("model-ref"));
		var stop = new java.util.concurrent.atomic.AtomicBoolean();
		assertThrows(InterruptedException.class,() -> ModelRuntime.execute(pack,"infer",Map.of("x",14),
				stop::get,s -> { if ("entered".equals(s)) stop.set(true); }));
		assertFalse(LocalModelManager.get().inUse(ref.substring(4)));
		assertThrows(java.io.IOException.class,() -> ModelRuntime.execute(pack,"infer",Map.of("x",13),()->false,s->{}));
		assertEquals("positive",ModelRuntime.execute(pack,"infer",Map.of(),()->false,s->{}).get("label"));
	}

	@Tag("external") @Test @Timeout(60) void imageAndPrivateWheel() throws Exception {
		Assumptions.assumeTrue(Boolean.getBoolean("neu.test.liveModel"));
		JSONObject pins = ModelRuntime.resolve(new JSONObject().put("packages",List.of("pillow==11.2.1")),()->false);
		var doc = ModelModules.example();
		doc.getJSONObject("profiles").put("cpu",pins.getJSONObject("profile"));
		doc.put("inputs",new org.json.JSONArray("[{\"name\":\"image\",\"type\":\"image\"}]"));
		doc.put("outputs",new org.json.JSONArray("[{\"name\":\"mask\",\"type\":\"image\"}]"));
		doc.put("helpers",new JSONObject().put("helper.py","def classify(pixel): return 255 if pixel > 127 else 0"));
		doc.put("adapter","""
				from PIL import Image
				from helper import classify
				import os
				def load(ctx): return classify
				def infer(model, task, inputs, ctx):
				    img = Image.open(inputs['image']).convert('L').point(model)
				    img.save(os.path.join(ctx['output'], 'mask.png'))
				    return {'mask':'mask.png'}
				""");
		var pack = new ModelPackage(doc);
		approve(pack);
		var image = new java.awt.image.BufferedImage(4,5,java.awt.image.BufferedImage.TYPE_INT_RGB);
		image.setRGB(1,1,0xffffff);
		var out = ModelRuntime.execute(pack,"infer",Map.of("image",image),()->false,System.out::println);
		var mask = (java.awt.image.BufferedImage)out.get("mask");
		assertEquals(255,mask.getRGB(1,1) & 255);
		assertEquals(0,mask.getRGB(0,0) & 255);
	}
}
