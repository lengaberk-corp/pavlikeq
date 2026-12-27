package com.pavlikeq.equalizer.interception;

interface IShizukuDumpService {
    String dumpAudioFlinger() = 1;
    String dumpParsedSessions() = 2;
    void destroy() = 16777114;
}
