// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.dhara;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.localization.DateWrapper;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.VideoStream;

import io.github.aysrot.core.AudioSource;
import io.github.aysrot.core.Backend;
import io.github.aysrot.core.ResolveException;
import io.github.aysrot.core.ResolveException.Kind;
import io.github.aysrot.core.Resolved;
import io.github.aysrot.core.Track;
import io.github.aysrot.core.VideoId;
import io.github.aysrot.core.VideoSource;

/** In-process backend built on NewPipeExtractor. */
public final class DharaBackend implements Backend {
    private static final String WATCH = "https://www.youtube.com/watch?v=";

    /** Initialises the extractor's process-wide state. */
    public DharaBackend() {
        NewPipe.init(new DharaDownloader());
    }

    @Override public String name() { return "dhara"; }

    @Override public List<Track> search(String query, int limit) throws ResolveException {
        try {
            SearchExtractor search = ServiceList.YouTube.getSearchExtractor(query);
            search.fetchPage();
            List<Track> out = new ArrayList<>();
            for (InfoItem item : search.getInitialPage().getItems()) {
                if (out.size() >= limit) break;
                if (!(item instanceof StreamInfoItem)) continue;
                StreamInfoItem s = (StreamInfoItem) item;
                try {
                    out.add(new Track(VideoId.parse(s.getUrl()), s.getName(), s.getUploaderName(), s.getDuration(),
                            s.getViewCount(), uploadDate(s.getUploadDate(), s.getTextualUploadDate())));
                } catch (ResolveException skip) {
                    // not a plain video link
                }
            }
            return out;
        } catch (IOException | ExtractionException e) {
            throw wrap(e);
        }
    }

    @Override public Resolved resolve(String id) throws ResolveException {
        try {
            StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, WATCH + id);
            List<AudioSource> sources = new ArrayList<>();
            for (org.schabi.newpipe.extractor.stream.AudioStream a : info.getAudioStreams()) {
                if (!a.isUrl() || a.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) continue;
                String mime = a.getFormat() == null ? "audio/*" : a.getFormat().getMimeType();
                sources.add(new AudioSource(a.getContent(), mime, a.getAverageBitrate(), null));
            }
            Track track = new Track(id, info.getName(), info.getUploaderName(), info.getDuration(),
                    info.getViewCount(), uploadDate(info.getUploadDate(), info.getTextualUploadDate()));
            List<VideoSource> videos = new ArrayList<>();
            // MP4 first: the engine keeps the first stream offered for each height.
            for (boolean mp4 : new boolean[]{true, false}) {
                addVideos(videos, info.getVideoStreams(), true, mp4);
                addVideos(videos, info.getVideoOnlyStreams(), false, mp4);
            }
            return new Resolved(track, sources, videos, name());
        } catch (IOException | ExtractionException e) {
            throw wrap(e);
        }
    }

    private static void addVideos(List<VideoSource> out, List<VideoStream> streams, boolean hasAudio, boolean mp4) {
        for (VideoStream v : streams) {
            if (!v.isUrl() || v.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) continue;
            if ((v.getFormat() == MediaFormat.MPEG_4) != mp4) continue;
            int height = v.getHeight() > 0 ? v.getHeight() : leadingNumber(v.getResolution());
            if (height > 0) out.add(new VideoSource(v.getContent(), height, hasAudio, null));
        }
    }

    /**
     * An exact date as YYYY-MM-DD; for an approximate one ("2 years ago") the source's own wording;
     * "" when the source gave nothing. Nothing is estimated here.
     */
    private static String uploadDate(DateWrapper date, String textual) {
        if (date != null && !date.isApproximation()) return date.offsetDateTime().toLocalDate().toString();
        return textual == null ? "" : textual.trim();
    }

    /** "720p60" gives 720; anything unreadable gives 0. */
    private static int leadingNumber(String resolution) {
        int n = 0;
        for (int i = 0; i < resolution.length() && i < 5 && Character.isDigit(resolution.charAt(i)); i++) {
            n = n * 10 + (resolution.charAt(i) - '0');
        }
        return n;
    }

    private static ResolveException wrap(Exception e) {
        Kind kind = Kind.BROKEN;
        if (e instanceof ReCaptchaException) kind = Kind.BLOCKED;
        else if (e instanceof ContentNotAvailableException) kind = Kind.UNAVAILABLE;
        else if (e instanceof IOException) kind = Kind.NETWORK;
        return new ResolveException(kind, "Dhara could not complete the request", e);
    }
}
