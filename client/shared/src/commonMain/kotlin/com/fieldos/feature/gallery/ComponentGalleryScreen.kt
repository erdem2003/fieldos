package com.fieldos.feature.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fieldos.core.model.Priority
import com.fieldos.core.model.WorkOrderStatus
import com.fieldos.designsystem.component.*
import com.fieldos.designsystem.icon.FosIcons
import com.fieldos.designsystem.theme.FosTheme

/**
 * Internal catalog of the design-system components, used to compare the Compose implementation
 * with the Figma component pages on every platform. Demo copy is intentionally not localized.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComponentGalleryScreen() {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(FosTheme.space.s24),
        verticalArrangement = Arrangement.spacedBy(FosTheme.space.s32),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s4)) {
            Text("Bileşen kataloğu", style = FosTheme.typography.h1, color = FosTheme.colors.textPrimary)
            Text("Figma DS sayfalarıyla birebir karşılaştırma için.", style = FosTheme.typography.bodySmall, color = FosTheme.colors.textSecondary)
        }

        Section("Buttons") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                FosButton("Yeni iş emri", {}, icon = FosIcons.Plus)
                FosButton("Detay", {}, style = FosButtonStyle.Secondary)
                FosButton("Reddet", {}, style = FosButtonStyle.Danger)
                FosButton("Tümünü gör", {}, style = FosButtonStyle.Ghost)
                FosButton("Devre dışı", {}, enabled = false)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                FosButton("Ara", {}, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Phone)
                FosButton("Mesaj", {}, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Message)
                FosButton("Kadıköy-1’i ata", {}, size = FosButtonSize.Small)
                FosIconButton(FosIcons.Phone, "Ara", {})
                FosIconButton(FosIcons.Send, "Gönder", {}, style = FosButtonStyle.Primary)
            }
        }

        Section("Badges & Indicators") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s8), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s8)) {
                WorkOrderStatus.entries.forEach { FosStatusBadge(it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) { Priority.entries.forEach { FosPriority(it) } }
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
                FosAvatar("ED", size = FosAvatarSize.Small); FosAvatar("ED"); FosAvatar("ED", size = FosAvatarSize.Large)
                FosAvatar("MA", brand = false); FosAvatarStack(listOf("MA", "ED", "SK")); FosCountBadge(5)
            }
        }

        Section("Form Controls") {
            var title by remember { mutableStateOf("") }
            var checks by remember { mutableStateOf(setOf(0)) }
            var range by remember { mutableStateOf("Bugün") }
            var toggle by remember { mutableStateOf(true) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                FosTextField(title, { title = it }, "İş emri başlığı", Modifier.widthIn(max = 320.dp), placeholder = "Örn. Trafo arızası — TM-14", helper = "Sahada görülecek kısa başlık.")
                FosTextField("Tr", {}, "İş emri başlığı", Modifier.widthIn(max = 320.dp), error = "Başlık zorunlu, en az 5 karakter.")
            }
            Column {
                listOf("Kişisel koruyucu ekipman giyildi", "Enerji kesildi ve kilitlendi", "Topraklama yapıldı").forEachIndexed { i, l ->
                    FosCheckbox(i in checks, { checks = if (it) checks + i else checks - i }, l, size = FosCheckboxSize.Large)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                FosSegmentedControl(listOf("Bugün", "7 gün", "30 gün"), range, { range = it }, { it })
                FosToggle(toggle, { toggle = it })
            }
        }

        Section("Data Display") {
            FosCard(Modifier.fillMaxWidth()) {
                Row {
                    FosKpiCell("Açık iş emri", "128", "+12 dünden")
                    FosKpiCell("SLA riski", "9", "3 kritik", FosKpiTone.Critical)
                    FosKpiCell("Ort. müdahale", "38 dk", "−4 dk bu hafta", FosKpiTone.Success)
                }
            }
        }

        Section("Feedback States") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FosTheme.space.s16), verticalArrangement = Arrangement.spacedBy(FosTheme.space.s16)) {
                FosStateBlock(FosStateType.Empty, "Bu filtrede iş emri yok", "Filtreleri temizleyin veya yeni bir iş emri oluşturun.") {
                    FosButton("Filtreleri temizle", {}, style = FosButtonStyle.Secondary, size = FosButtonSize.Small)
                    FosButton("Yeni iş emri", {}, size = FosButtonSize.Small, icon = FosIcons.Plus)
                }
                FosStateBlock(FosStateType.Error, "İş emirleri yüklenemedi", "Sunucuya ulaşılamadı. Bağlantınızı kontrol edip tekrar deneyin.") {
                    FosButton("Tekrar dene", {}, style = FosButtonStyle.Secondary, size = FosButtonSize.Small, icon = FosIcons.Sync)
                }
                FosSkeletonList(modifier = Modifier.widthIn(max = 420.dp))
            }
            FosBanner("Çevrimdışı · 3 değişiklik senkron bekliyor", FosBannerTone.Offline)
            FosBanner("WO-2481 güncellenemedi: durum sunucuda değişmiş", FosBannerTone.Error)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(FosTheme.space.s12)) {
        Text(title.uppercase(), style = FosTheme.typography.overline, color = FosTheme.colors.textTertiary)
        content()
    }
}
