package com.spisokryadom.app

import android.app.Application
import com.spisokryadom.app.widget.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Current purchase transitions, independently of the removed timed-reveal implementation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35],application=Application::class)
class Audit331MotionTest {
    private val settings=WidgetSettings()
    private fun row(id:Long=1,bought:Boolean=false,revision:String="pending")=WidgetItem.Purchase(
        WidgetPurchase(id,"stable-$id",100,200,bought,"Товар $id","1 шт",false,revision,true))
    @Before fun reset(){WidgetPurchaseMotion.clear()}
    @After fun clear(){WidgetPurchaseMotion.clear()}

    @Test fun onePurchaseMovesInEachHostButOnlyItsOwnDatabase(){
        val a=row();val b=row(2);val before=listOf(a,b)
        WidgetPurchaseMotion.present(1,"db",settings,before,before,0)
        WidgetPurchaseMotion.present(2,"db",settings,before,before,0)
        WidgetPurchaseMotion.present(3,"other-db",settings,before,before,0)
        WidgetPurchaseMotion.begin(a.row,"db",10)
        val after=listOf(b,row(bought=true,revision="committed"))
        for(id in 1..2){
            val moving=WidgetPurchaseMotion.present(id,"db",settings,after,after,20)
            assertEquals(listOf(1L,2L),moving.first.map{it.stableId});assertEquals(setOf(1L),moving.second)
            assertTrue((moving.first.first() as WidgetItem.Purchase).row.bought)
        }
        assertTrue(WidgetPurchaseMotion.present(3,"other-db",settings,after,after,20).second.isEmpty())
        WidgetPurchaseMotion.clear(1)
        assertTrue(WidgetPurchaseMotion.present(1,"db",settings,after,after,30).second.isEmpty())
        assertEquals(setOf(1L),WidgetPurchaseMotion.present(2,"db",settings,after,after,30).second)
    }

    @Test fun databaseSettingsDeletionAndNewPurchaseDiscardCachedFrames(){
        for(change in 0..3){
            WidgetPurchaseMotion.clear()
            val a=row();val b=row(2);val before=listOf(a,b)
            WidgetPurchaseMotion.present(1,"db",settings,before,before,0)
            WidgetPurchaseMotion.begin(a.row,"db",10)
            val canonical=when(change){2->listOf(b);3->listOf(b,row(3),row(bought=true));else->listOf(b,row(bought=true))}
            val after=WidgetPurchaseMotion.present(1,if(change==0)"restored"else "db",
                if(change==1)settings.copy(textSize=20)else settings,canonical,canonical,20)
            assertEquals(canonical,after.first);assertTrue(after.second.isEmpty())
        }
    }

    @Test fun filteredBoughtRowLeavesBrieflyThenOnlyCanonicalRowsRemain(){
        val s=settings.copy(showBought=false);val header=WidgetItem.Header("g","Группа")
        val a=row();val b=row(2);val before=listOf(header,a,b)
        WidgetPurchaseMotion.present(1,"db",s,before,before,0)
        WidgetPurchaseMotion.begin(a.row,"db",10)
        val canonical=listOf(header,b);val current=listOf(header,b,row(bought=true,revision="done"))
        val moving=WidgetPurchaseMotion.present(1,"db",s,canonical,current,20)
        assertEquals(listOf(header.stableId,1L,2L),moving.first.map{it.stableId})
        assertEquals(setOf(1L),moving.second)
        val settled=WidgetPurchaseMotion.present(1,"db",s,canonical,current,191)
        assertEquals(canonical,settled.first);assertTrue(settled.second.isEmpty())
    }
}
