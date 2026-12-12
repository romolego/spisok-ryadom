package com.spisokryadom.app.util

import com.spisokryadom.app.data.entity.ProductPhotoEntity
import org.json.JSONArray
import org.json.JSONObject

/** Ordered shop gallery; the first image is the primary photo. */
object ShopPhotos {
    // Older restores used the same URI for every missing file. The editor identifies photos by URI.
    private fun distinctMissingPhotos(photos:List<ProductPhotoEntity>):List<ProductPhotoEntity> {
        val first=photos.indexOfFirst{it.uri=="unavailable"}
        if(first<0)return photos
        val used=photos.mapTo(mutableSetOf()){it.uri}
        return photos.mapIndexed{i,photo->
            if(i==first||photo.uri!="unavailable")photo else {
                var suffix=i
                while(!used.add("unavailable:$suffix"))suffix++
                photo.copy(uri="unavailable:$suffix")
            }
        }
    }

    fun decode(raw:String):List<ProductPhotoEntity> {
        val rows=JSONArray(raw);require(rows.length()<=5){"Не больше 5 фотографий магазина"}
        val photos=(0 until rows.length()).map{i->val row=rows.getJSONObject(i)
            require(row.get("uri") is String&&row.get("caption") is String){"Неверная фотография магазина"}
            ProductPhotoEntity(0,i,row.getString("uri"),row.getString("caption")).also{
                require(it.uri.isNotBlank()&&it.caption.length<=1000&&'\u0000' !in it.caption){"Неверная фотография магазина"}
            }
        }
        return distinctMissingPhotos(photos)
    }
    fun encode(photos:List<ProductPhotoEntity>):String {
        require(photos.size<=5)
        return JSONArray(distinctMissingPhotos(photos).map{JSONObject().put("uri",it.uri).put("caption",it.caption)}).toString().also{decode(it)}
    }
}
