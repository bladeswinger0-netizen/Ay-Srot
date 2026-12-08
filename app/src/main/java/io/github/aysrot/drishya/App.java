// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import android.app.Application;

import java.util.ArrayList;
import java.util.List;

import io.github.aysrot.core.Backend;
import io.github.aysrot.core.SetuBackend;
import io.github.aysrot.core.SrotEngine;
import io.github.aysrot.dhara.DharaBackend;

/** Owns the engine: Dhara inside the app, plus the optional Setu backup. */
public final class App extends Application {
    private DharaBackend dhara;
    private SrotEngine engine;

    private SrotEngine createEngine() {
        if (dhara == null) dhara = new DharaBackend();
        List<Backend> backends = new ArrayList<>();
        backends.add(dhara);
        String token = "";
        try {
            token = new Library(this).backupToken();
        } catch (RuntimeException e) {
            // Keep native playback available if the optional token cannot be read.
        }
        if (!token.isEmpty()) {
            backends.add(new SetuBackend("http://127.0.0.1:8765", token));
        }
        return new SrotEngine(backends);
    }

    synchronized SrotEngine.Lease acquireEngine() {
        if (engine == null) engine = createEngine();
        return engine.acquireLease();
    }

    synchronized void rebuildEngine() {
        SrotEngine retired = engine;
        engine = null;
        if (retired != null) retired.close();
    }
}
