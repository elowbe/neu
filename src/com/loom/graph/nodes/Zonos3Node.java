package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.zonos3.Zonos3Support;

/** Local Zyphra ZONOS3-Mini text-to-speech, with automatic runtime and weight downloads. */
public final class Zonos3Node extends Node {
    {
        nodeDescription = "Speaks text with Zyphra ZONOS3-Mini, locally, in 44 languages at 44.1 kHz. Picks one of 27 built-in voices from the voice dropdown, blends two, or clones the voice of an Audio clip connected to voice. controls steer delivery and voice design by name (happy, angry, sad, calm, scared, pace, projection, lively, pitch, age, gender, deep, raspy, soft, accents such as british) or as raw set.direction doses, and control-spans apply them to chosen words. Also edits an existing recording to say new text (edit-audio), guards against skipped words (laci), plays while generating, and passes any other API field through options. Installs its runtime and downloads weights into Neu's model storage on first use; returns an Audio object, the WAV path, the seed used, and the available voices and control names.";
    }

    private final Zonos3Support runner = new Zonos3Support(this);

    public Zonos3Node(Graph graph) {
        super(graph);
        runner.addAttributes();
        async = true;
    }

    @Override public void execute() { runner.execute(); }
    @Override public void onGraphReset() { runner.cancel(); super.onGraphReset(); }
}
