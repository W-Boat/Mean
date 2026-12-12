package io.github.mangi.eta.mean.engine

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.agent.model.AgentUserContentPart
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.ProviderRequest

private const val JPEG_HEADER = "data:image/jpeg;base64,"
internal const val VISION_UNAVAILABLE = "当前日常模型不支持读图，请切换视觉模型，或在附件中选择“仅 OCR”"

/** AttachmentStore downscales and re-encodes the selected images before entering the engine. */
internal fun MeanRequest.requireImageConsent() {
    if (images.isEmpty()) return
    if (automatic || scheduled || fromDesktop || toolsConfirmed) {
        throw MeanFailure("请在手机上主动发起只读图片问答，或在附件中选择“仅 OCR”")
    }
    if (images.size > 4) throw MeanFailure("每次最多发送 4 张图片，请减少选择，或切换为仅 OCR")
    if (!imageConsent()) throw MeanFailure("图片授权已变更，已停止发送。请重新选择附件")
}

internal fun MeanRequest.validateVision(config: AgentModelClient.ModelConfig) {
    if (images.isEmpty()) return
    requireImageConsent()
    if (!config.supportsImageInput) throw MeanFailure(VISION_UNAVAILABLE)
    for (image in images) {
        val payloadLength = image.reference.length - JPEG_HEADER.length
        if (image.mimeType != "image/jpeg" || !image.reference.startsWith(JPEG_HEADER) ||
            image.bytes <= 0 || payloadLength.toLong() != ((image.bytes + 2L) / 3L) * 4L ||
            (image.width ?: 0) !in 1..1600 || (image.height ?: 0) !in 1..1600
        ) throw MeanFailure("图片未完成压缩，请重新添加或在附件中选择“仅 OCR”")
    }
}

/** Check the actual outgoing parts as well as the original permission, before every provider call. */
internal fun MeanRequest.checkImagePayload(request: ProviderRequest, lane: Lane) {
    if (request.toolResultImages.isNotEmpty() || request.messages.any { it is AgentMessage.ToolResult && it.images.isNotEmpty() }) {
        throw MeanFailure("工具不能附带图片")
    }
    val parts = request.messages.filterIsInstance<AgentMessage.User>()
        .flatMap { it.parts.filterIsInstance<AgentUserContentPart.Image>() }
    if (images.isEmpty() && parts.isEmpty()) return
    if (lane != Lane.PRIMARY || request.purpose.allowsTools || request.tools.isNotEmpty() ||
        parts.size != images.size || parts.indices.any { index ->
            parts[index].reference != images[index].reference || parts[index].mimeType != images[index].mimeType
        }
    ) throw MeanFailure("图片或发送范围已变更，请重新确认")
    validateVision(request.config)
}
