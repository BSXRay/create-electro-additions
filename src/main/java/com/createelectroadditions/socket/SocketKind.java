package com.createelectroadditions.socket;

import net.minecraft.world.phys.Vec3;

// what a socket's connection bar carries: plain DC on two pins, only numbered since which one is plus depends on
// the source (hovering a wire over a pin shows its voltage), or real three phase on L1 L2 L3 N, each also with an
// extra data pin for the computercraft addon's data cables. nodes are in model pixels on the bar, contacts give the
// pin each of the plug's conductors meets (L1 or +, N or -, L2, L3, data), -1 where the socket has none
public enum SocketKind {
    DC(false, false, pins(7, 9), new int[] {0, 1}, new String[] {"Node 1", "Node 2"}),
    THREE_PHASE(true, false, pins(5.5, 7, 8.5, 10), new int[] {0, 3, 1, 2}, new String[] {"L1", "L2", "L3", "N"}),
    DC_DATA(false, true, pins(6, 8, 10), new int[] {0, 1, -1, -1, 2}, new String[] {"Node 1", "Node 2", "D"}),
    THREE_PHASE_DATA(true, true, pins(5, 6.5, 8, 9.5, 11), new int[] {0, 3, 1, 2, 4},
            new String[] {"L1", "L2", "L3", "N", "D"}),
    // the hose connector: fluid, not current. no pins, only fluid plugs fit, see HoseFluidPassage
    FLUID(false, false, new Vec3[0], new int[0], new String[0]);

    public final boolean threePhase;
    public final boolean data;

    final Vec3[] nodes;
    final int[] contacts;
    final String[] labels;

    public boolean fluid() {
        return this == FLUID;
    }

    // how far the collar leans: the power sockets lean like a wall socket, the fluid ones stand straight
    public float tilt() {
        return fluid() ? 0.0f : NozzleSocketBlock.TILT_DEGREES;
    }

    SocketKind(boolean threePhase, boolean data, Vec3[] nodes, int[] contacts, String[] labels) {
        this.threePhase = threePhase;
        this.data = data;
        this.nodes = nodes;
        this.contacts = contacts;
        this.labels = labels;
    }

    // the copper wire pins standing on the connection bar behind the hinge, see the socket models
    private static Vec3[] pins(double... xs) {
        Vec3[] out = new Vec3[xs.length];
        for (int i = 0; i < xs.length; i++) {
            out[i] = new Vec3(xs[i], 3, 14.1);
        }
        return out;
    }

    // the pins sit 2 pixels apart on the short bars, 1.5 on the long ones, the hitboxes must stay smaller than that
    float nodeSize() {
        return (nodes.length <= 3 ? 2.0f : 1.4f) / 16f;
    }
}
