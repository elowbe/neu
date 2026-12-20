package com.loom.graph.nodes;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.util.ArrayList;
import java.util.List;

public class ExtractTriggerWordsNode extends Node {
    {
        nodeDescription = "Extracts trigger-word badge text from the supplied HTML document using a Civitai-specific Trigger Words table selector and removes the copy label.";
    }

	public ExtractTriggerWordsNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Document.class, "document", IOState.INPUT, true));
		addAttribute(new Attribute(this, ArrayList.class, "triggerWords", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Document doc = (Document) getAttribute("document").getValue();
		List<String> triggerWords = new ArrayList<>();
		
		if (doc != null) {
			// Find the trigger words row and then get all the badge divs containing the words
			Elements badges = doc.select("tr:has(td:contains(Trigger Words)) .mantine-Group-root.mantine-i72d0e");
			
			// Extract the text from each badge, removing the trailing "copy" text
			for (Element badge : badges) {
				String text = badge.text();
				// Remove the word "copy" that appears at the end of each trigger word
				text = text.replace("copy", "").trim();
				triggerWords.add(text);
			}
		}
		
		getAttribute("triggerWords").setValue(triggerWords);
	}
}