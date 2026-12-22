package com.loom.modelmodules;

import java.nio.file.Path;
import org.json.JSONObject;

/** Headless authoring and verification. Trust is specific to the reviewed package and plan. */
public final class ModelCli {
	private ModelCli() {}

	public static void main(String[] args) throws Exception {
		if (args.length == 0) {
			System.out.println(ModelPackage.FORMAT);
			System.out.println("example | resolve JSON | inspect FILE | generate FILE ROOT | test FILE [INPUTS_JSON] [EXPECTED_JSON]");
			return;
		}
		switch (args[0]) {
			case "example" -> System.out.println(ModelModules.example().toString(2));
			case "resolve" -> System.out.println(ModelRuntime.resolve(new JSONObject(args[1]),()->false).toString(2));
			case "inspect" -> {
				ModelPackage pack = ModelPackage.read(Path.of(args[1]));
				JSONObject doc = pack.json();
				String adapter = doc.remove("adapter").toString();
				System.out.println(doc.toString(2) + "\n" + adapter + "\nPackage digest " + pack.digest);
				JSONObject inputs = args.length > 2 ? new JSONObject(args[2]) : new JSONObject();
				String plan = ModelRuntime.plan(pack,inputs.optString("variant",pack.defaultVariant()),
						inputs.optString("device","auto"));
				System.out.println(plan + "\nOnly after reviewing this code and its dependencies, use -Dneu.model.approve="
						+ ModelPackage.hash(pack.digest + "\n" + plan));
			}
			case "generate" -> System.out.println(ModelModules.publish(ModelPackage.read(Path.of(args[1])), Path.of(args[2])));
			case "test" -> System.out.println(ModelModules.test(ModelPackage.read(Path.of(args[1])),
					args.length > 2 ? new JSONObject(args[2]) : new JSONObject(),
					args.length > 3 ? new JSONObject(args[3]) : new JSONObject(),()->false,System.out::println));
			default -> throw new IllegalArgumentException("Unknown model command " + args[0]);
		}
	}
}
