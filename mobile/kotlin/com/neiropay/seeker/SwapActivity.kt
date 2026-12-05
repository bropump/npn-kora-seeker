package com.neiropay.seeker

import android.os.Bundle
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.content.Intent
import android.net.Uri
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.res.painterResource
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class SwapActivity : ComponentActivity() {
    private val worker=Executors.newSingleThreadExecutor()
    private var auth:CancellationSignal?=null
    private var busy by mutableStateOf(false)
    private var status by mutableStateOf("")
    private var balanceChecked by mutableStateOf(false)
    private var balance by mutableStateOf<Long?>(null)
    private var quote by mutableStateOf<Swap?>(null)
    private var pending by mutableStateOf(false)
    private var sig by mutableStateOf("")
    private lateinit var rpc:String
    private lateinit var payer:String
    private val journal by lazy { getSharedPreferences("swap-"+payer,0) }
    private fun syncReceipt(){
        val wasPending=pending
        pending=journal.contains("pending")
        if(wasPending&&!pending)refreshBalance()
        sig=if(pending)JSONObject(journal.getString("pending","{}")!!).getString("sig") else journal.getString("lastSig","").orEmpty()
    }
    private fun task(work:()->()->Unit){
        if(busy)return
        busy=true
        worker.execute{
            val done=try {work()}catch(e:Exception) {
                val msg=(e as? IllegalStateException)?.message ?: "Request interrupted. Check your receipt or refresh the quote."
                {status=msg;quote=null}
            }
            runOnUiThread{if(!isDestroyed){done();syncReceipt();busy=false}}
        }
    }
    private fun approve(q:Swap){
        if(busy)return
        busy=true
        auth=CancellationSignal()
        BiometricPrompt.Builder(this).setTitle("Approve NEIRO to SOL swap")
            .setSubtitle("Swap "+TransferQuote.units(q.amount,6)+" NEIRO")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL).build()
            .authenticate(auth!!,mainExecutor,object:BiometricPrompt.AuthenticationCallback(){
                override fun onAuthenticationError(code:Int,msg:CharSequence){busy=false;status=msg.toString()}
                override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){
                    if(isDestroyed||isFinishing)return
                    busy=false;quote=null
                    task { Swap.submit(q,journal);{status="Submitted to Solana"} }
                }
            })
    }
    private fun refreshBalance(){
        worker.execute{
            val value=runCatching{TransferQuote.operatorNeiro(rpc,payer)}.getOrNull()
            runOnUiThread{if(!isDestroyed){balance=value;balanceChecked=true}}
        }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(state:Bundle?){
        super.onCreate(state);enableEdgeToEdge()
        val ready=runCatching{
            payer=JSONObject(File(filesDir,"operator-info.json").readText()).getString("payer")
            rpc=SettingsVault.load(getSharedPreferences("settings",0)).getString("rpc")
            syncReceipt();status=journal.getString("last","").orEmpty()
        }.isSuccess
        if(ready)refreshBalance()
        setContent { NpnTheme {
            var amount by remember {mutableStateOf("")}
            LaunchedEffect(pending,busy){if(pending&&!busy){kotlinx.coroutines.delay(4500);task{
                val s=Swap.check(rpc,journal,false);{status=s}
            }}}
            val q=quote
            Scaffold(modifier=Modifier.fillMaxSize().imePadding(),
                topBar={TopAppBar(title={Text("Swap NEIRO to SOL")},navigationIcon={
                    IconButton(onClick={finish()}){Icon(painterResource(R.drawable.ms_arrow_back),"Back")}
                })},
                bottomBar={Surface(tonalElevation=2.dp){Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal=20.dp,vertical=8.dp)){
                if(!pending)Button(enabled=ready&&!busy&&amount.isNotBlank(),modifier=Modifier.fillMaxWidth(),onClick={
                    if(q!=null)approve(q) else {
                        val raw=runCatching{amount.trim().toBigDecimal().movePointRight(6).longValueExact()}.getOrNull()
                        if(raw==null||raw<=0)status="Enter a positive amount with up to six decimal places."
                        else if(balance!=null && raw>balance!!)status="Amount exceeds your available NEIRO."
                        else task {val next=Swap(rpc,payer,raw);{quote=next;status=""}}
                    }
                }){Text(if(q==null)"Review swap" else "Confirm swap")}
                if(pending)OutlinedButton(enabled=!busy,onClick={task{val s=Swap.check(rpc,journal,true);{status=s}}}){Text("Retry saved swap")}
                }}}
            ){insets->Column(Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                if(!ready){Text("Start the operator to create its wallet first.");return@Column}
                OutlinedTextField(amount,{amount=it;quote=null;status=""},enabled=!busy&&!pending,label={Text("Amount")},placeholder={Text("0.00")},suffix={Text("NEIRO")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Text(balance?.let{"Available   "+TransferQuote.units(it,6)+" NEIRO"}?:if(balanceChecked)"NEIRO balance unavailable" else "Checking NEIRO balance…")
                    TextButton(enabled=!busy&&!pending&&(balance?:0)>0,onClick={amount=TransferQuote.units(balance!!,6);quote=null;status=""}){Text("Use max")}
                }
                if(q!=null){
                    Text("Estimated return   "+TransferQuote.units(q.expected,9)+" SOL")
                    Text("Minimum received   "+TransferQuote.units(q.minimum,9)+" SOL")
                    Text("Network fee   "+TransferQuote.units(q.fee,9)+" SOL")
                    if(q.expected<=q.fee)Text("The network fee is at least as much SOL as this swap returns.",color=MaterialTheme.colorScheme.error)
                    Text("Raydium · 0.5% slippage limit. Temporary account rent of "+TransferQuote.units(q.rent,9)+" SOL returns in the same transaction.")
                }
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(status.isNotBlank())Text(status)
                if(sig.isNotEmpty())TextButton(onClick={startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://orbmarkets.io/tx/"+sig)))}){Text("View receipt on Orb")}
            }}
        }}
    }
    override fun onDestroy(){auth?.cancel();worker.shutdown();super.onDestroy()}
}
