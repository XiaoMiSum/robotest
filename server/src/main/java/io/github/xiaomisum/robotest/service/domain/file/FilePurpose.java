package io.github.xiaomisum.robotest.service.domain.file;

/**
 * 文件用途（文件管理详设 4.2 / 5.2）：决定扩展名白名单与大小上限。
 */
public final class FilePurpose {

    public static final String GENERIC = "generic";
    public static final String MARKDOWN_IMAGE = "markdown-image";
    public static final String BUG_ATTACHMENT = "bug-attachment";
    public static final String REQUIREMENT_IMPORT = "requirement-import";
    public static final String RUNNER_SCREENSHOT = "runner-screenshot";

    private FilePurpose() {
    }
}
