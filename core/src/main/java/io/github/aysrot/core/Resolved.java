// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Result of resolving a track: metadata plus every usable audio and video source. */
public final class Resolved {
    public final Track track;
    public final List<AudioSource> sources;
    /** One per height, tallest first. */
    public final List<VideoSource> videos;
    public final String backend;
    /** Subtitle tracks the source offered; empty when none. */
    public final List<Caption> captions;

    public Resolved(Track track, List<AudioSource> sources, String backend) {
        this(track, sources, Collections.<VideoSource>emptyList(), backend);
    }

    /**
     * For each height a stream with sound beats a silent one, otherwise the first offered wins.
     * Silent streams are dropped when there is no separate audio to pair them with.
     */
    public Resolved(Track track, List<AudioSource> sources, List<VideoSource> videos, String backend) {
        this(track, sources, videos, Collections.<Caption>emptyList(), backend);
    }

    public Resolved(Track track, List<AudioSource> sources, List<VideoSource> videos, List<Caption> captions,
                    String backend) {
        Map<Integer, VideoSource> byHeight = new TreeMap<>(Collections.<Integer>reverseOrder());
        for (VideoSource v : videos) {
            if (!v.hasAudio && sources.isEmpty()) continue;
            VideoSource held = byHeight.get(v.height);
            if (held == null || (v.hasAudio && !held.hasAudio)) byHeight.put(v.height, v);
        }
        this.videos = Collections.unmodifiableList(new ArrayList<>(byHeight.values()));
        this.track = track;
        this.sources = Collections.unmodifiableList(new ArrayList<>(sources));
        this.backend = backend;
        this.captions = Collections.unmodifiableList(new ArrayList<>(captions));
    }

    /** Tallest video not above the cap, else the shortest; null if there is no video. */
    public VideoSource video(int maxHeight) {
        // A negative cap means Auto: videos are already sorted tallest first.
        if (maxHeight < 0) return videos.isEmpty() ? null : videos.get(0);
        for (VideoSource v : videos) if (v.height <= maxHeight) return v;
        return videos.isEmpty() ? null : videos.get(videos.size() - 1);
    }

    /** Highest bitrate not above the cap; if all are above it, the lowest. */
    public AudioSource best(int maxKbps) {
        AudioSource under = null, lowest = null;
        for (AudioSource s : sources) {
            if (lowest == null || s.bitrateKbps < lowest.bitrateKbps) lowest = s;
            if (s.bitrateKbps <= maxKbps && (under == null || s.bitrateKbps > under.bitrateKbps)) under = s;
        }
        return under != null ? under : lowest;
    }
}
