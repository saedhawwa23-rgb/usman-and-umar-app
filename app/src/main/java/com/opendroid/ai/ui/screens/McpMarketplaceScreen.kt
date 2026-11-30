package com.opendroid.ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opendroid.ai.core.mcp.McpConnectionPrefill
import com.opendroid.ai.core.mcp.McpMarketplaceServer
import com.opendroid.ai.core.mcp.popularMcpServers
import com.opendroid.ai.ui.components.BrandButton
import com.opendroid.ai.ui.components.SectionHeading
import com.opendroid.ai.ui.theme.AppTheme

@Composable
fun McpMarketplaceScreen(
    onConnect: (McpConnectionPrefill) -> Unit,
    servers: List<McpMarketplaceServer> = popularMcpServers,
) {
    val colors = AppTheme.colors
    SectionHeading(
        title = "MCP Marketplace",
        subtitle = "Discover trusted servers and connect them in one tap",
    )
    servers.forEach { server ->
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.elevatedCardColors(),
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(server.icon, contentDescription = server.category, tint = colors.electricBlue)
                    Column(Modifier.weight(1f)) {
                        Text(server.displayName, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(server.category, color = colors.electricBlue, fontSize = 11.sp)
                    }
                    Text(
                        if (server.requiresToken) "TOKEN REQUIRED" else "READY TO CONNECT",
                        color = if (server.requiresToken) colors.accentRed else colors.emerald,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(server.description, color = colors.textSecondary, fontSize = 12.sp)
                Text(server.endpoint, color = colors.textSecondary, fontSize = 10.sp)
                BrandButton(
                    text = if (server.requiresToken) "CONNECT" else "INSTALL",
                    onClick = {
                        onConnect(
                            McpConnectionPrefill(
                                displayName = server.displayName,
                                endpoint = server.endpoint,
                                authType = if (server.requiresToken) "API Key/Bearer Token" else "None",
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
