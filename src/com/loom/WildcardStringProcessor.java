package com.loom;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class WildcardStringProcessor {
    private static final Random random = new Random();

    public static String processString(String input) {
        return processRecursive(input);
    }

    private static String processRecursive(String input) {
        int start = -1;
        int end = -1;
        int depth = 0;
        int maxDepth = 0;
        int maxDepthStart = -1;

        for (int i = 0; i < input.length(); i++) {
            if (input.charAt(i) == '[') {
                depth++;
                if (depth > maxDepth) {
                    maxDepth = depth;
                    maxDepthStart = i;
                }
            } else if (input.charAt(i) == ']') {
                if (depth == maxDepth) {
                    start = maxDepthStart;
                    end = i;
                    break;
                }
                depth--;
            }
        }

        if (start == -1 || end == -1) {
            return input;
        }

        String before = input.substring(0, start);
        String after = input.substring(end + 1);
        String wildcardContent = input.substring(start + 1, end);

        List<WeightedOption> options = parseWeightedOptions(wildcardContent);
        String chosenOption = chooseWeightedRandom(options);

        return processRecursive(before + chosenOption + after);
    }

    private static List<WeightedOption> parseWeightedOptions(String input) {
        List<WeightedOption> options = new ArrayList<>();
        int start = 0;
        int depth = 0;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
            } else if (c == '|' && depth == 0) {
                options.add(parseOption(input.substring(start, i).trim()));
                start = i + 1;
            }
        }
        options.add(parseOption(input.substring(start).trim()));
        return options;
    }

    private static WeightedOption parseOption(String rawOption) {
        String[] parts = rawOption.split(":");
        String value = parts[0].trim();
        int weight = 1;

        if (parts.length == 2) {
            try {
                weight = Integer.parseInt(parts[1].trim());
            } catch (NumberFormatException e) {
                weight = 1;
            }
        }

        return new WeightedOption(value, weight);
    }

    private static String chooseWeightedRandom(List<WeightedOption> options) {
        int totalWeight = options.stream().mapToInt(opt -> opt.weight).sum();
        int r = random.nextInt(totalWeight);
        int cumulative = 0;

        for (WeightedOption option : options) {
            cumulative += option.weight;
            if (r < cumulative) {
                return option.value;
            }
        }

        // Fallback
        return options.get(0).value;
    }

    private static class WeightedOption {
        String value;
        int weight;

        WeightedOption(String value, int weight) {
            this.value = value;
            this.weight = weight;
        }
    }

    public static void main(String[] args) {
        String input = "The [[happy:1|sad:2] cat|[blue:1|red:3] dog] is going to the [grocery store:1|bank:2].";
        String result = processString(input);
        System.out.println(result);
    }
}
