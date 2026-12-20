package clovis;

import org.junit.jupiter.api.Test;

import java.util.List;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.StringAppendNode;
import com.loom.graph.nodes.StringExtractPhraseNode;
import com.loom.graph.nodes.StringReplaceNode;

/** Regression checks for the beginner text-processing tutorial examples. */
public final class StringProcessingTutorialGraphTest {

	@Test
	void regression() {
		checkAppendExample();
		checkReplaceExample();
		checkExtractPhraseExample();
		checkCatalogSections();
		System.out.println("String processing tutorial graph test passed");
	}

	private static void checkAppendExample() {
		Graph graph = new Graph();
		StringAppendNode append = new StringAppendNode(graph);
		append.properties.put("quick_string1", "Hello, ");
		append.properties.put("quick_string2", "Neu!");

		run(graph, append);
		check("Hello, Neu!".equals(append.getAttribute("output").getValue()),
				"String Append tutorial must produce Hello, Neu!");
	}

	private static void checkReplaceExample() {
		Graph graph = new Graph();
		StringReplaceNode replace = new StringReplaceNode(graph);
		replace.properties.put("quick_input", "Hello, {item to replace}!");
		replace.properties.put("quick_target", "{item to replace}");
		replace.properties.put("quick_replacement", "Neu");

		run(graph, replace);
		check("Hello, Neu!".equals(replace.getAttribute("output").getValue()),
				"String Replace tutorial must use and replace the braced placeholder");
	}

	private static void checkExtractPhraseExample() {
		Graph graph = new Graph();
		StringExtractPhraseNode extract = new StringExtractPhraseNode(graph);
		extract.properties.put("quick_input", "Order: [blue mug] Status: shipped");
		extract.properties.put("quick_startPhrase", "[");
		extract.properties.put("quick_endPhrase", "]");
		extract.properties.put("quick_includeDelimiters", false);

		run(graph, extract);
		check("blue mug".equals(extract.getAttribute("output").getValue()),
				"String Extract Phrase tutorial must return only the text between brackets");
	}

	private static void checkCatalogSections() {
		List<TutorialManager.TutorialInfo> tutorials = new TutorialManager(null).tutorials();
		check(tutorials.get(0).subcategory() == TutorialManager.Subcategory.GETTING_STARTED,
				"Hello World must be in Getting Started");
		check(tutorials.get(1).subcategory() == TutorialManager.Subcategory.GETTING_STARTED,
				"Connect Nodes must be in Getting Started");
		for (String id : List.of("string-append", "string-replace", "string-extract-phrase")) {
			var lesson = tutorials.stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow();
			check(lesson.complexity() == TutorialManager.Complexity.BEGINNER
					&& lesson.subcategory() == TutorialManager.Subcategory.TEXT_PROCESSING,
					id + " must be in beginner Text Processing");
		}
	}

	private static void run(Graph graph, Node operation) {
		graph.reset();
		operation.setInputs();
		operation.execute();
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
