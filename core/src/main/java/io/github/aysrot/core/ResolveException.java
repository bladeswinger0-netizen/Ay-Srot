// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

/** Why a backend failed. The kind decides whether it counts against the backend's health. */
public class ResolveException extends Exception {
    public enum Kind {
        /** The track itself is private, removed or restricted. Not the backend's fault. */
        UNAVAILABLE,
        /** This backend does not implement the requested operation. */
        UNSUPPORTED,
        /** The service refused us (rate limit, bot check). */
        BLOCKED,
        NETWORK,
        /** The backend could not understand the response, usually meaning it is outdated. */
        BROKEN,
        TIMEOUT,
        BAD_INPUT
    }

    private static final long serialVersionUID = 1L;

    public final Kind kind;

    public ResolveException(Kind kind, String message) { super(message); this.kind = kind; }

    public ResolveException(Kind kind, String message, Throwable cause) { super(message, cause); this.kind = kind; }
}
