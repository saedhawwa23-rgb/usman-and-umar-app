package com.opendroid.ai.core.mcp

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.graphics.vector.ImageVector

/** A curated MCP server users can discover and connect from the marketplace. */
data class McpMarketplaceServer(
    val id: String,
    val displayName: String,
    val endpoint: String,
    val description: String,
    val category: String,
    val icon: ImageVector,
    val requiresToken: Boolean = false,
)

data class McpConnectionPrefill(
    val displayName: String,
    val endpoint: String,
    val authType: String,
)

enum class McpHealthStatus { CONNECTED, OFFLINE, AUTH_ERROR }

data class McpServerHealth(
    val name: String,
    val endpoint: String,
    val status: McpHealthStatus,
    val latencyMs: Long? = null,
    val message: String? = null,
)

val popularMcpServers = listOf(
    McpMarketplaceServer(
        id = "deepwiki",
        displayName = "DeepWiki",
        endpoint = "https://mcp.deepwiki.com/mcp",
        description = "Reads GitHub repositories and explains their code.",
        category = "Knowledge",
        icon = Icons.Filled.MenuBook,
    ),
    McpMarketplaceServer(
        id = "apify_osint",
        displayName = "Apify OSINT",
        endpoint = "https://mcp.apify.com",
        description = "OSINT and web research tools powered by Apify.",
        category = "Research",
        icon = Icons.Filled.Search,
        requiresToken = true,
    ),
    McpMarketplaceServer(
        id = "context7",
        displayName = "Context7",
        endpoint = "https://mcp.context7.com/mcp",
        description = "Up-to-date coding documentation for your agent.",
        category = "Developer tools",
        icon = Icons.Filled.Code,
    ),
    McpMarketplaceServer(
        id = "network_tools",
        displayName = "The Network Tools",
        endpoint = "https://thenetworktools.com/mcp",
        description = "DNS, WHOIS, and practical network diagnostics.",
        category = "Networking",
        icon = Icons.Filled.Dns,
    ),
)
