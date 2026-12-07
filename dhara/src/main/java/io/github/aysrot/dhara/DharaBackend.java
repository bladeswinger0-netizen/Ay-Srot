// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.dhara;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.List;

import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo;
import org.schabi.newpipe.extractor.playlist.PlaylistInfo;
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.localization.DateWrapper;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.SubtitlesStream;
import org.schabi.newpipe.extractor.stream.VideoStream;

import io.github.aysrot.core.AudioSource;
import io.github.aysrot.core.Backend;
import io.github.aysrot.core.Caption;
import io.github.aysrot.core.ResolveException;
import io.github.aysrot.core.ResolveException.Kind;
import io.github.aysrot.core.Resolved;
import io.github.aysrot.core.Track;
import io.github.aysrot.core.VideoId;
import io.github.aysrot.core.PlaylistRef;
import io.github.aysrot.core.VideoSource;

/** In-process backend built on NewPipeExtractor. */
public final class DharaBackend implements Backend {
    private static final String WATCH = "https://www.youtube.com/watch?v=";
    private static final java.util.regex.Pattern PLAYLIST_ID =
            java.util.regex.Pattern.compile("(?:[?&]list=|/playlist/)([A-Za-z0-9_-]{10,64})");

    private static final int MAX_RESULTS = 100;
    private static final int MAX_CONTINUATION_PAGES = 10;

    /**
     * Builds a fingerprint from all NewPipe continuation state.
     * Page does not define value equality, so compare its exposed fields.
     */
    private static String continuationKey(
            org.schabi.newpipe.extractor.Page page) {
        StringBuilder key = new StringBuilder();

        appendKeyPart(key, page.getUrl());
        appendKeyPart(key, page.getId());
        appendKeyPart(key, page.getIds() == null
                ? null : page.getIds().toString());
        appendKeyPart(key, page.getCookies() == null
                ? null : new TreeMap<String, String>(
                        page.getCookies()).toString());
        appendKeyPart(key, Arrays.toString(page.getBody()));

        return key.toString();
    }

    private static void appendKeyPart(StringBuilder key, String value) {
        if (value == null) {
            key.append("-1:");
        } else {
            key.append(value.length()).append(':').append(value);
        }
    }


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
                            s.getViewCount(), uploadDate(s.getUploadDate(), s.getTextualUploadDate()),
                            channelId(s.getUploaderUrl())));
                } catch (ResolveException skip) {
                    // not a plain video link
                }
            }
            return out;
        } catch (IOException | ExtractionException e) {
            throw wrap(e);
        }
    }

    /** Fetches a channel's uploads directly through NewPipe; no external bridge is required. */
    @Override public List<Track> channelVideos(String channelId, int limit) throws ResolveException {
        try {
            String url = "https://www.youtube.com/channel/" + channelId;
            ChannelInfo channel = ChannelInfo.getInfo(ServiceList.YouTube, url);
            ListLinkHandler videosTab = null;
            for (ListLinkHandler tab : channel.getTabs()) {
                String tabUrl = tab.getUrl() == null ? "" : tab.getUrl().toLowerCase(java.util.Locale.ROOT);
                if (tabUrl.endsWith("/videos") || tabUrl.contains("/videos?")) {
                    videosTab = tab;
                    break;
                }
            }
            if (videosTab == null) {
                throw new ResolveException(Kind.UNAVAILABLE, "This channel has no public videos tab");
            }
            ChannelTabInfo page = ChannelTabInfo.getInfo(ServiceList.YouTube, videosTab);
            List<Track> out = new ArrayList<>();
            for (InfoItem item : page.getRelatedItems()) {
                if (out.size() >= Math.max(1, limit)) break;
                if (!(item instanceof StreamInfoItem)) continue;
                StreamInfoItem stream = (StreamInfoItem) item;
                try {
                    out.add(new Track(VideoId.parse(stream.getUrl()), stream.getName(), stream.getUploaderName(),
                            stream.getDuration(), stream.getViewCount(),
                            uploadDate(stream.getUploadDate(), stream.getTextualUploadDate()), channelId));
                } catch (ResolveException | RuntimeException skip) {
                    // Ignore malformed or non-video entries without losing the rest of the channel.
                }
            }
            return out;
        } catch (ResolveException e) {
            throw e;
        } catch (IOException | ExtractionException e) {
            throw wrap(e);
        }
    }


    /** Lists public playlists from a channel's native Playlists tab. */
    @Override public List<PlaylistRef> channelPlaylists(String channelId, int limit)
            throws ResolveException {
        try {
            String url = "https://www.youtube.com/channel/" + channelId;
            ChannelInfo channel = ChannelInfo.getInfo(ServiceList.YouTube, url);
            ListLinkHandler playlistsTab = null;

            for (ListLinkHandler tab : channel.getTabs()) {
                String tabUrl = tab.getUrl() == null ? "" :
                        tab.getUrl().toLowerCase(java.util.Locale.ROOT);
                if (tabUrl.contains("/playlists")) {
                    playlistsTab = tab;
                    break;
                }
            }

            if (playlistsTab == null) {
                throw new ResolveException(Kind.UNAVAILABLE,
                        "This channel has no public playlists tab");
            }

            int max = Math.max(1, Math.min(limit, MAX_RESULTS));
            List<PlaylistRef> out = new ArrayList<>();
            Set<String> seenPlaylistIds = new HashSet<>();
            ChannelTabInfo page = ChannelTabInfo.getInfo(ServiceList.YouTube, playlistsTab);

            appendPlaylists(out, page.getRelatedItems(), max, seenPlaylistIds);
            org.schabi.newpipe.extractor.Page next = page.getNextPage();

            int continuationPages = 0;
            Set<String> seenContinuations = new HashSet<>();
            while (out.size() < max && next != null
                    && continuationPages < MAX_CONTINUATION_PAGES
                    && seenContinuations.add(continuationKey(next))) {
                InfoItemsPage<InfoItem> more =
                        ChannelTabInfo.getMoreItems(ServiceList.YouTube, playlistsTab, next);
                appendPlaylists(out, more.getItems(), max, seenPlaylistIds);
                next = more.getNextPage();
                continuationPages++;
            }
            if (next != null && out.size() < max) {
                throw new ResolveException(Kind.BROKEN,
                        "Channel playlist pagination stopped before completion");
            }
            return out;
        } catch (ResolveException e) {
            throw e;
        } catch (IOException | ExtractionException e) {
            throw wrap(e);
        }
    }

    private static void appendPlaylists(List<PlaylistRef> out,
            List<InfoItem> items, int max, Set<String> seenIds) {
        for (InfoItem item : items) {
            if (out.size() >= max) break;
            if (!(item instanceof PlaylistInfoItem)) continue;

            PlaylistInfoItem playlist = (PlaylistInfoItem) item;
            String url = playlist.getUrl();
            if (url == null) continue;

            java.util.regex.Matcher match = PLAYLIST_ID.matcher(url);
            if (!match.find()) continue;

            String id = match.group(1);
            if (seenIds.add(id)) {
                out.add(new PlaylistRef(id, playlist.getName(),
                        playlist.getStreamCount()));
            }
        }
    }

    /** Loads a public playlist and follows continuation pages up to the requested limit. */
    @Override public List<Track> playlistVideos(String playlistId, int limit)
            throws ResolveException {
        try {
            int max = Math.max(1, Math.min(limit, MAX_RESULTS));
            String url = "https://www.youtube.com/playlist?list=" + playlistId;
            PlaylistInfo page = PlaylistInfo.getInfo(ServiceList.YouTube, url);

            List<Track> out = new ArrayList<>();
            Set<String> seenTrackIds = new HashSet<>();
            appendPlaylistTracks(out, page.getRelatedItems(), max, seenTrackIds);
            org.schabi.newpipe.extractor.Page next = page.getNextPage();

            int continuationPages = 0;
            Set<String> seenContinuations = new HashSet<>();
            while (out.size() < max && next != null
                    && continuationPages < MAX_CONTINUATION_PAGES
                    && seenContinuations.add(continuationKey(next))) {
                InfoItemsPage<StreamInfoItem> more =
                        PlaylistInfo.getMoreItems(ServiceList.YouTube, url, next);
                appendPlaylistTracks(out, more.getItems(), max, seenTrackIds);
                next = more.getNextPage();
                continuationPages++;
            }
            if (next != null && out.size() < max) {
                throw new ResolveException(Kind.BROKEN,
                        "Playlist pagination stopped before completion");
            }
            return out;
        } catch (IOException | ExtractionException e) {
            throw wrap(e);
        }
    }

    private static void appendPlaylistTracks(List<Track> out,
            List<StreamInfoItem> items, int max, Set<String> seenIds) {
        for (StreamInfoItem stream : items) {
            if (out.size() >= max) break;
            try {
                String id = VideoId.parse(stream.getUrl());
                Track track = new Track(id, stream.getName(), stream.getUploaderName(),
                        stream.getDuration(), stream.getViewCount(),
                        uploadDate(stream.getUploadDate(),
                                stream.getTextualUploadDate()),
                        channelId(stream.getUploaderUrl()));
                if (seenIds.add(id)) out.add(track);
            } catch (ResolveException | RuntimeException skip) {
                // Skip malformed or non-video playlist entries.
            }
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
            // Views, date, channel and captions are extras: if any of them misbehaves, playback must not suffer.
            Track track;
            try {
                track = new Track(id, info.getName(), info.getUploaderName(), info.getDuration(),
                        info.getViewCount(), uploadDate(info.getUploadDate(), info.getTextualUploadDate()),
                        channelId(info.getUploaderUrl()));
            } catch (RuntimeException e) {
                track = new Track(id, info.getName(), info.getUploaderName(), info.getDuration());
            }
            List<VideoSource> videos = new ArrayList<>();
            // MP4 first: the engine keeps the first stream offered for each height.
            for (boolean mp4 : new boolean[]{true, false}) {
                addVideos(videos, info.getVideoStreams(), true, mp4);
                addVideos(videos, info.getVideoOnlyStreams(), false, mp4);
            }
            List<Caption> captions = new ArrayList<>();
            try {
                for (SubtitlesStream c : info.getSubtitles()) {
                    if (captions.size() >= 12) break;
                    try {
                        if (!c.isUrl() || c.getFormat() != MediaFormat.VTT) continue;
                        captions.add(new Caption(c.getContent(), c.getLanguageTag(), c.getDisplayLanguageName(),
                                c.isAutoGenerated()));
                    } catch (RuntimeException skip) {
                        // one odd caption track is simply left out
                    }
                }
            } catch (RuntimeException e) {
                captions.clear();
            }
            return new Resolved(track, sources, videos, captions, name());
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

    private static final java.util.regex.Pattern CHANNEL_URL =
            java.util.regex.Pattern.compile("/channel/(UC[A-Za-z0-9_-]{22})");

    /** The channel id inside an uploader link, or "" when the link has another shape. */
    private static String channelId(String uploaderUrl) {
        if (uploaderUrl == null) return "";
        java.util.regex.Matcher m = CHANNEL_URL.matcher(uploaderUrl);
        return m.find() ? m.group(1) : "";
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
