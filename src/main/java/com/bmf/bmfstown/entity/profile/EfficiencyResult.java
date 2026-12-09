package com.bmf.bmfstown.entity.profile;

import java.util.ArrayList;
import java.util.List;

/** Ordered, replayable efficiency calculation. The hot gameplay path does not allocate explanation rows. */
public record EfficiencyResult(List<Row> rows, double total) {
    public enum Op { BASE, MULTIPLY, MINIMUM, MAXIMUM, SET, INFO, TICKS }
    /** name and optional detail are localization keys, never pre-localized server strings. */
    public record Row(Op op, String name, String detail, double value) {}
    public EfficiencyResult { rows = List.copyOf(rows); }
    public static final EfficiencyResult EMPTY = new EfficiencyResult(List.of(), 1.0);

    public static final class Calculation {
        private final ArrayList<Row> rows;
        private double value;
        public Calculation(boolean explain) { rows = explain ? new ArrayList<>() : null; }
        public double value() { return value; }
        public void apply(Op op, String name, String detail, double n) {
            if (op == Op.MULTIPLY && n == 1 || op == Op.MINIMUM && value >= n || op == Op.MAXIMUM && value <= n) return;
            value = fold(value, op, n);
            if (rows != null) rows.add(new Row(op, name, detail, n));
        }
        public EfficiencyResult snapshot() {
            if (rows == null) throw new IllegalStateException("numeric-only calculation");
            return new EfficiencyResult(rows, value);
        }
    }
    public static double fold(double previous, Op op, double n) {
        return switch (op) {
            case BASE, SET -> n;
            case MULTIPLY -> previous * n;
            case MINIMUM -> Math.max(previous, n);
            case MAXIMUM -> Math.min(previous, n);
            case INFO, TICKS -> previous;
        };
    }
}
