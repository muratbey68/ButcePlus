package com.my.butceyonetimi

import retrofit2.http.GET

interface TcmbService {
    @GET("kurlar/today.xml")
    suspend fun getExchangeRates(): TcmbResponse
}
