package me.sumihiran.auctionhouse.traffic;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * How many commands a second there are over the course of a run.
 *
 * @param stages the parts of the run, one after the other, each with a rate of its own
 */
record Load(List<Stage> stages) {

    /**
     * Part of a run at one rate.
     *
     * @param commandsPerSecond the rate of all commands, including the settlements that the
     * auction house sends itself
     * @param length how long the stage takes
     * @param measured whether to report on the stage, which isn't done for a warm-up
     */
    record Stage(int commandsPerSecond, Duration length, boolean measured) {}

    Load {
        stages = List.copyOf(stages);
        if (stages.isEmpty() || stages.stream().anyMatch(stage -> !stage.length.isPositive())) {
            throw new IllegalArgumentException("every load needs a stage, and every stage some time");
        }
    }

    /**
     * Read a load that is written as {@code rate:seconds} for each stage, with commas in between.
     *
     * @param text the measured stages, such as {@code 100:60,1000:30,100:60}
     * @param warmUp the time before them at the rate of the first; may be zero
     * @return the load
     * @throws IllegalArgumentException if the text can't be read
     */
    static Load parse(String text, Duration warmUp) {
        var stages = new ArrayList<Stage>();
        for (String stage : text.split(",")) {
            String[] parts = stage.strip().split(":");
            if (parts.length != 2) {
                throw new IllegalArgumentException("a stage is written as rate:seconds, not " + stage);
            }
            stages.add(new Stage(Integer.parseInt(parts[0]), Duration.ofSeconds(Integer.parseInt(parts[1])), true));
        }
        if (!warmUp.isZero()) {
            stages.addFirst(new Stage(stages.getFirst().commandsPerSecond, warmUp, false));
        }
        return new Load(stages);
    }

    /**
     * Return the time from the start of the run to the start of a stage. The one after the last
     * starts when the run ends.
     */
    Duration startOf(int stage) {
        return stages.subList(0, stage).stream().map(Stage::length).reduce(Duration.ZERO, Duration::plus);
    }

    /**
     * Return the length of the run.
     */
    Duration length() {
        return startOf(stages.size());
    }
}
