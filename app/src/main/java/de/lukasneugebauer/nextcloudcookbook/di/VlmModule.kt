package de.lukasneugebauer.nextcloudcookbook.di

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import de.lukasneugebauer.nextcloudcookbook.recipescan.data.RoutingVlmRecipeExtractor
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.VlmRecipeExtractor
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.ScannedRecipeParser
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class VlmBindingsModule {
    @Binds
    @Singleton
    abstract fun bindVlmRecipeExtractor(impl: RoutingVlmRecipeExtractor): VlmRecipeExtractor
}

@Module
@InstallIn(SingletonComponent::class)
object VlmProvidesModule {
    @Provides
    @Singleton
    fun provideScannedRecipeParser(): ScannedRecipeParser = ScannedRecipeParser()
}
