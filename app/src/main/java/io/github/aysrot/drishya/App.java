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

    synchronized SrotEngine engine() {
        if (engine == null) {
            if (dhara == null) dhara = new DharaBackend();
            List<Backend> backends = new ArrayList<>();
            backends.add(dhara);
            String token = new Library(this).backupToken();
            if (!token.isEmpty()) backends.add(new SetuBackend("http://127.0.0.1:8765", token));
            engine = new SrotEngine(backends);
        }
        return engine;
    }

    synchronized void rebuildEngine() {
        if (engine != null) engine.close();
        engine = null;
    }
}
