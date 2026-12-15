package studio.laureltrim.presentation

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import studio.laureltrim.contract.*
import studio.laureltrim.core.R
import studio.laureltrim.domain.SalonRules

@Composable private fun MembershipCard() {
    val s=LocalScreen.current;val customer=s.identity.child("customer");val terms=s.identity.child("terms")
    var show by rememberSaveable{mutableStateOf(false)}
    Hero("Membership",terms.str("tier"),s.identity.child("profile").str("full_name")+" · "+s.identity.str("points")+" points")
    Action(if(show) "Hide membership QR" else "Show membership QR"){show=!show}
    if(show) {
        val value=customer.str("card_number")
        val qr=remember(value){QRCodeWriter().encode(value,BarcodeFormat.QR_CODE,1,1)}
        Panel {
            Canvas(Modifier.size(190.dp).background(Color.White).semantics{contentDescription="Membership QR for salon check-in"}) {
                val module=size.minDimension/qr.width
                for(y in 0 until qr.height) for(x in 0 until qr.width) if(qr[x,y])
                    drawRect(Color.Black,Offset(x*module,y*module),Size(module+.15f,module+.15f))
            }
            Text(value,style=MaterialTheme.typography.bodySmall)
        }
    }
}
@Composable fun Wallet(management:Boolean) {
    val s=LocalScreen.current;val model=LocalModel.current;var page by rememberSaveable{mutableIntStateOf(0)}
    Section(if(management) "Salon payments" else "Your wallet")
    if(!management) MembershipCard()
    Remote("wallet",obj("page" to page)){data->
        if(!management) {
            Section("Membership plans")
            val regular=data.rows("benefits").firstOrNull{it.str("tier")=="REGULAR"}
            regular?.let {Detail("Regular",it.str("description","Standard studio membership"))}
            val plans=data.rows("plans")
            plans.forEach {pl->Panel {
                Detail(SalonRules.label(pl.str("tier"))+" · "+pl.str("months")+" months",pl.str("description"));Money(pl.str("price"))
                EditAction("Select plan","plan_buy",listOf(Field("auto_renew","Renew from my gift balance, or send an invoice","false","bool")),
                    obj("plan_id" to pl.str("id")),detail="The new term starts when this invoice is settled. It replaces your current paid plan.")
            }}
            data.rows("subscriptions").forEach {sub->Panel {
                Detail(SalonRules.label(sub.child("terms").str("tier"))+" · "+SalonRules.label(sub.str("effective_status")),
                    listOf(sub.str("starts_at").take(10),sub.str("expires_at").take(10)).filter{it.isNotBlank()}.joinToString(" – "))
                if(sub.str("effective_status")=="active") EditAction("Renewal settings","plan_renewal",listOf(
                    Field("enabled","Renew from my gift balance, or send an invoice",sub.optBoolean("auto_renew").toString(),"bool")),obj("id" to sub.str("id")))
                if(sub.str("effective_status") in listOf("active","pending")) EditAction("Cancel membership","plan_cancel",extra=obj("id" to sub.str("id")),
                    detail="Paid benefits end immediately. Your account keeps Regular access.")
            }}
            Section("Gift cards");EditAction("Buy a gift card","gift_buy",listOf(Field("amount","Card value ("+s.currency+")",type="number")))
            data.rows("cards").forEach {g->Panel{Detail(if(g.optBoolean("active")) "Available balance" else "Awaiting payment");Money(g.str("balance"))
                if(g.str("code").isNotBlank()) {Text("Gift code");androidx.compose.foundation.text.selection.SelectionContainer { Text(g.str("code")) }}
            }}
            Section("Loyalty rewards")
            data.rows("rewards").forEach{r->Panel{Detail(r.str("name"),r.str("points")+" points");EditAction("Redeem reward","reward_redeem",extra=obj("id" to r.str("id")))}}
            data.rows("vouchers").forEach{r->Panel{Detail(r.str("name"),r.str("code")+" · "+if(r.optBoolean("used")) "Collected" else "Show at salon")}}
            data.rows("points").forEach{p->Detail(p.str("points")+" points",p.str("reason")+" · "+p.str("created_at").take(10))}
        }
        if(s.can("cash.collect")) EditAction("Collect loyalty voucher","reward_collect",listOf(Field("code","Voucher code")))
        Section("Invoices & payments")
        val payments=data.rows("payments")
        if(payments.isEmpty()) Empty("No invoices have been issued.")
        payments.forEach{p->key(p.str("id")){PaymentCard(p,management)}}
        Pager(page,maxOf(payments.size,data.rows("subscriptions").size,data.rows("points").size,data.rows("cards").size)){page=it}
        Action("Refresh wallet"){model.refresh()}
    }
}
@Composable private fun PaymentCard(p:JSONObject,management:Boolean) {
    val model=LocalModel.current;val s=LocalScreen.current;val context=LocalContext.current;val id=p.str("id")
    val unpaid=p.str("status") in listOf("pending","failed") && p.optBoolean("payable",true)
    Panel{
        Detail(p.str("label"),(if(management) p.str("customer")+" · " else "")+SalonRules.label(p.str("status")))
        Money(p.str("amount"))
        if(unpaid && !management) {
            var method by rememberSaveable { mutableStateOf("online") }
            Select("Pay with",listOf(Choice("online","Online checkout"),Choice("card","Card"),Choice("bkash","bKash"),Choice("nagad","Nagad")),method){method=it}
            Primary("Open secure checkout") {
                model.command("checkout",obj("id" to id,"method" to method)) {result->
                    val url=result.str("url")
                    if(SalonRules.checkoutLink(url)) {
                        runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}.onFailure{model.notice("No browser is available")}
                    }
                }
            }
            if(p.isNull("gift_card_id")) EditAction("Pay with gift code","gift_redeem",listOf(Field("code","Gift code")),obj("id" to id))
            Text("Cash can be collected at the salon.",style=MaterialTheme.typography.bodySmall)
        }
        if(unpaid && s.can("cash.collect")) EditAction("Record cash received","cash",extra=obj("id" to id),detail=SalonRules.money(p.str("amount"),s.currency))
        Receipt(p)
        if(p.str("paid_at").isNotBlank()) {
            if(s.can("refund.manage") && p.str("status")!="refunded" && p.str("amount").toBigDecimal().signum()>0) {
                val offline=p.str("method") in listOf("cash","gift_card")
                EditAction("Refund payment",if(offline) "refund" else "online_refund",
                    listOf(Field("amount","Refund amount",type="number"),Field("reason","Reason")),obj("id" to id))
            }
        }
    }
}
@Composable private fun Receipt(payment:JSONObject) {
    val context=LocalContext.current;val model=LocalModel.current;val scope=rememberCoroutineScope()
    val paid=payment.str("paid_at").isNotBlank()
    val documentLabel=if(paid) "Payment receipt" else "Invoice"
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")){uri->
        if(uri!=null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val doc=PdfDocument()
                    try {
                        val page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,1).create());val brush=Paint(Paint.ANTI_ALIAS_FLAG)
                        val logo=runCatching { BitmapFactory.decodeResource(context.resources,R.drawable.laurel_trim_logo) }.getOrNull()
                        val titleX=if(logo!=null) {
                            val dst=Rect(48,46,96,94)
                            val clip=Path().apply { addOval(RectF(48f,46f,96f,94f),Path.Direction.CW) }
                            page.canvas.save()
                            page.canvas.clipPath(clip)
                            page.canvas.drawBitmap(logo,null,dst,Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                            page.canvas.restore()
                            val ring=Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                style=Paint.Style.STROKE; strokeWidth=1.5f; color=android.graphics.Color.rgb(214,173,101)
                            }
                            page.canvas.drawCircle(72f,70f,24f,ring)
                            if(!logo.isRecycled) logo.recycle()
                            108f
                        } else 48f
                        brush.color=android.graphics.Color.rgb(32,40,32);brush.textSize=30f
                        page.canvas.drawText("LAUREL & TRIM",titleX,80f,brush);brush.textSize=18f
                        page.canvas.drawText(documentLabel,48f,128f,brush);brush.textSize=12f
                        val lines=listOf("Invoice  "+payment.str("id"),"Issued  "+payment.str("paid_at",payment.str("created_at")),"Customer  "+payment.str("customer"),
                            "Item  "+payment.str("label"),"Tender  "+SalonRules.label(payment.str("method")),"Status  "+SalonRules.label(payment.str("status")),
                            (if(paid) "Collected  " else "Invoice amount  ")+SalonRules.money(payment.str("amount"),payment.str("currency")),"Refunded  "+SalonRules.money(payment.str("refunded"),payment.str("currency")))
                        lines.forEachIndexed{i,line->page.canvas.drawText(line,48f,176f+i*27f,brush)}
                        doc.finishPage(page);context.contentResolver.openOutputStream(uri)?.use{doc.writeTo(it)} ?: error("Document unavailable")
                    } finally {doc.close()}
                }
                model.notice(documentLabel+" saved")
            }catch(e:Exception){model.handle(e)}
        }
    }
    Action(if(paid) "Download receipt" else "Download invoice"){export.launch("Laurel-Trim-"+payment.str("id")+".pdf")}
}
