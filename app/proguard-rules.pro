# ass-media (styled subtitles) reads these two private MatroskaExtractor fields by reflection; R8 must not rename or
# drop them, or embedded SSA/ASS fails at runtime in release builds only.
-keepclassmembers class androidx.media3.extractor.mkv.MatroskaExtractor {
    private androidx.media3.extractor.ExtractorOutput extractorOutput;
    private final androidx.media3.common.util.ParsableByteArray subtitleSample;
}
