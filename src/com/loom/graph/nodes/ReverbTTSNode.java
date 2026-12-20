package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.systemone.ReverbTTSSupport;

/** Local Software Mansion Reverb-TTS text-to-speech and voice cloning, with automatic dependency and model downloads. */
public final class ReverbTTSNode extends Node {
    {
        nodeDescription = "Speaks text with Software Mansion's Reverb-TTS, locally, in English, German, French, Spanish, Italian, Polish and Portuguese at 24 kHz. Picks one of 16 preset voices from the voice dropdown, or clones a voice zero-shot from a 3-10 s clip (an Audio value or a path) with its exact transcript in voice-text; save-voice-path keeps a cloned voice as .npz for later runs. Any voice can speak any of the seven languages. speed and duration set the length, seed makes takes repeatable, and numbers, dates and symbols are read out as words. Installs its dependencies and downloads about 2 GB of weights (the model and its audio codec) into Neu's model storage on first use; keep-loaded keeps the model in memory between runs. Returns an Audio object, the audio file path and the seed used. The weights are licensed CC BY-NC 4.0: non-commercial use only.";
    }

    private final ReverbTTSSupport runner = new ReverbTTSSupport(this);

    public ReverbTTSNode(Graph graph) {
        super(graph);
        runner.addAttributes();
        async = true;
    }

    @Override public void execute() { runner.execute(); }
    @Override public void onGraphReset() { runner.cancel(); super.onGraphReset(); }
}
